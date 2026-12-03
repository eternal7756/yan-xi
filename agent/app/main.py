import asyncio
import contextvars
import os
from contextlib import asynccontextmanager

import uvicorn
from fastapi import FastAPI, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, StreamingResponse
from starlette.concurrency import iterate_in_threadpool
from langchain_core.messages import AIMessageChunk
from pydantic import BaseModel

from app.agent import chat, get_agent
from app.client.main_service import request_location_ctx, request_token_ctx
from app.compress import maybe_compress
from app.config import settings
from app.identity import resolve_thread_id
from app.ratelimit import limiter

# 预初始化：消除首问冷启动（agent 图编译 + chromadb 向量库首次加载）。
# 实测不预热时首问偶发 20s+（GLM 首连 / chroma 加载），预热后首问 < 2s。
@asynccontextmanager
async def lifespan(app):
    try:
        get_agent()
        from app.rag.retriever import get_retriever
        get_retriever()
        print("[startup] agent & retriever 预热完成")
    except Exception as e:  # noqa: BLE001
        print("[startup] 预热失败(非致命):", e)
    yield


app = FastAPI(title="研席 AI Agent", lifespan=lifespan)
# 收紧 CORS：只允许研席前端来源（nginx 8080）跨域直连本服务，不再全开 "*"，
# 避免任意第三方网页以开发号身份调用业务接口。生产环境请按实际域名配置。
_FRONTEND_ORIGINS = [
    "http://127.0.0.1:8080",
    "http://localhost:8080",
]
app.add_middleware(
    CORSMiddleware, allow_origins=_FRONTEND_ORIGINS, allow_methods=["*"], allow_headers=["*"]
)

_STATIC_INDEX = os.path.abspath(
    os.path.join(os.path.dirname(__file__), "..", "static", "index.html")
)


class ChatReq(BaseModel):
    session_id: str
    message: str
    token: str | None = None  # 做法A：前端透传用户登录 token
    lat: float | None = None  # 前端浏览器定位纬度（可选，拿不到则由工具回退默认城市中心）
    lng: float | None = None  # 前端浏览器定位经度（可选）


@app.post("/chat")
def chat_endpoint(req: ChatReq, request: Request):
    _check_rate_limit(req, request)
    reply = chat(req.session_id, req.message, req.token, req.lat, req.lng)
    return {"reply": reply}


def _check_rate_limit(req: ChatReq, request: Request):
    """双维度滑动窗口限流：IP 全局 + 单会话。超限抛 429。

    会话维度 key 加固（P0 关联）：原先用前端可控的 session_id，换一个 sid 即可绕过限流。
    已登录时改用 token 指纹（换 sid 无效），匿名才回退 session_id。
    """
    ip = request.client.host if request.client else "unknown"
    if not limiter.allow(ip, settings.rl_ip_limit, settings.rl_ip_window):
        raise HTTPException(status_code=429, detail="请求过于频繁，请稍后再试")
    sess_key = ("tok:" + req.token[:24]) if req.token else ("sess:" + req.session_id)
    if not limiter.allow(sess_key, settings.rl_session_limit,
                         settings.rl_session_window):
        raise HTTPException(status_code=429, detail="发言太快啦，请稍候再发~")


@app.post("/chat/stream")
async def chat_stream_endpoint(req: ChatReq, request: Request):
    """真·逐字流式：用同步 agent.stream()（stream_mode=messages）逐块吐出 AIMessageChunk。

    为什么不用异步 astream_events()：RedisSaver 0.5.x 只实现了同步 checkpoint
    （get_tuple/put），异步 aget_tuple/aput 是基类 NotImplementedError，异步流必崩。
    同步 stream() 走同步 checkpointer，逐字效果一样有，还不踩坑。

    线程与 ContextVar：agent.stream() 是同步阻塞生成器，必须在线程池里迭代
    （iterate_in_threadpool），否则阻塞事件循环；但 token/position 存在 ContextVar，
    线程池不自动继承，所以用 copy_context().run() 在线程里手动设置。
    """
    _check_rate_limit(req, request)
    # 会话隔离（P0）：thread_id 由服务端从 token 解析的 uid 构造，前端 session_id 仅作后缀。
    thread_id = resolve_thread_id(req.session_id, req.token)
    maybe_compress(thread_id)
    agent = get_agent()

    def sync_chunks():
        """在线程池里跑的同步生成器：逐块 yield AI 回复文本。"""
        request_token_ctx.set(req.token)
        request_location_ctx.set(
            (req.lng, req.lat) if (req.lat is not None and req.lng is not None) else None
        )
        try:
            started = False
            for msg, _meta in agent.stream(
                {"messages": [("user", req.message)]},
                config={
                    "configurable": {"thread_id": thread_id},
                    "recursion_limit": 12,  # 与 chat() 一致，多步循环上限防死循环
                },
                stream_mode="messages",
            ):
                if not isinstance(msg, AIMessageChunk) or not msg.content:
                    continue
                c = msg.content
                if isinstance(c, list):  # 部分模型 content 是结构化列表
                    c = "".join(
                        p.get("text", "") if isinstance(p, dict) else str(p) for p in c
                    )
                if not isinstance(c, str) or not c:
                    continue
                if not started:
                    if not c.strip():
                        continue  # 跳过开头纯空白块
                    c = c.lstrip()
                    started = True
                yield c
        finally:
            request_token_ctx.set(None)
            request_location_ctx.set(None)

    async def event_gen():
        ctx = contextvars.copy_context()
        try:
            # iterate_in_threadpool 在线程池里迭代同步生成器，逐块转发，不阻塞事件循环；
            # copy_context 保证 sync_chunks 里 set 的 ContextVar 在线程池可见。
            async for chunk in iterate_in_threadpool(ctx.run(sync_chunks)):
                yield chunk
        except Exception as e:  # noqa: BLE001
            yield f"（Agent 执行出错）{type(e).__name__}: {e}"

    return StreamingResponse(event_gen(), media_type="text/plain; charset=utf-8")


@app.get("/health")
def health():
    return {"status": "ok"}


@app.get("/")
def index():
    if os.path.exists(_STATIC_INDEX):
        return FileResponse(_STATIC_INDEX)
    return {"detail": "前端未找到，请确认 static/index.html 存在"}


if __name__ == "__main__":
    uvicorn.run("app.main:app", host="0.0.0.0", port=8000, reload=False)

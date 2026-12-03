"""主服务 REST 防腐层：Agent 通过这里调用 Java 研席主服务的既有 /api 接口，
不直接依赖 Java 的 DTO / 异常，用自己的模型适配（隔离 AI 易变逻辑与稳定业务）。

设计要点：所有异常（HTTP 4xx/5xx、连不上、超时）都转成结构化 dict 返回，
而不是抛异常。这样 Agent 能拿到可读原因并转述给用户，避免 FastAPI 直接 500。
"""
import contextvars
import httpx

from app.config import settings

# 复用同一个 httpx.Client（内含 keep-alive 连接池），避免每次调用主服务都重新创建客户端。
# 实测（750 次 A/B，打 127.0.0.1:8081 无副作用接口）：每次新建 Client 平均 26.5ms，
# 复用后 1.1ms，单次调用省约 25ms；20 并发 x15 请求的墙钟省 50%+。
# httpx.Client 是线程安全的，可供 FastAPI 多请求并发共享；进程退出时由 GC/解释器统一回收。
_HTTP_CLIENT = httpx.Client(
    timeout=10.0,
    limits=httpx.Limits(max_connections=50, max_keepalive_connections=20),
)

# 做法A（前端透传 token）：每个请求到来时在请求作用域内设置当前用户 token，
# 工具调用 get/post 时若未显式传 token，就回退到「请求级 token → 自动登录 token → .env 的 DEV_USER_TOKEN」。
# 这样 LLM 不必自己携带/猜测 token，业务 Tool 也能拿到真实登录态。
request_token_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar(
    "request_token", default=None
)

# 请求级用户位置（经度, 纬度）。前端通过浏览器定位自动获取并透传，无需用户手动输入；
# 查附近空间等工具读取它作为坐标，拿不到则用 config 里的默认城市中心。
request_location_ctx: contextvars.ContextVar[tuple | None] = contextvars.ContextVar(
    "request_location", default=None
)


def _headers(token: str | None = None) -> dict:
    # 注意：主服务登录拦截器直接用 authorization 头原文拼 Redis key（不剥 "Bearer "），
    # 因此这里必须发「裸 token」，不能带 "Bearer " 前缀。
    headers = {"Content-Type": "application/json"}
    if token:
        headers["authorization"] = token
    return headers


def _url(path: str) -> str:
    return settings.main_service_url + path


def _resolve_token(explicit: str | None):
    """返回 (token, used_auto)。优先级：显式 > 请求级(前端透传) > 自动登录(仅调试) > 无 token。

    重要（安全）：终端用户未登录（前端未带 token）时，默认【不再自动登录成开发账号】，
    而是返回 None，让主服务的登录拦截器自然返回 401，再由工具转成「请先登录」提示。
    只有显式开启 DEV_AUTOLOGIN（本地调试）时，才用 DEV_PHONE 顶替，方便自测个人能力。
    """
    if explicit:
        return explicit, False
    rt = request_token_ctx.get()
    if rt:
        return rt, False
    if settings.dev_autologin:
        try:
            from app.auth import get_token
            return get_token(), True
        except Exception:
            return settings.dev_user_token, False
    # 匿名终端用户：不带 token，交由主服务判定（公开接口正常返回，需登录接口返回 401）。
    return None, False


def _err(status: int | None, detail: str) -> dict:
    msg = {
        401: "您尚未登录，无法查看或操作该内容。请先在研席 App/网页登录后重试（登录后才能查预约、签到、学习动态等个人数据）。",
        403: "没有权限访问该接口。",
        404: "接口不存在，请确认主服务已启动且接口路径正确。",
        500: "主服务内部错误。",
    }.get(status, f"调用主服务失败（HTTP {status}）")
    return {"error": True, "status": status, "message": msg, "detail": detail[:200]}


def data(resp):
    """把防腐层返回值规整为『可展示文本』：出错时返回友好文案，成功时取 data 字段。"""
    if isinstance(resp, dict) and resp.get("error"):
        return resp.get("message") or "调用业务接口失败"
    if isinstance(resp, dict):
        return resp.get("data", resp)
    return resp


def _request(method: str, path: str, *, token: str | None = None,
             params: dict | None = None, json: dict | None = None) -> dict:
    token, used_auto = _resolve_token(token)
    last_err: Exception | None = None
    resp = None
    # 网络层错误（连接被拒 / 超时）多为瞬时抖动，自动重试一次；业务 4xx/5xx 不重试。
    for _ in range(2):
        try:
            resp = _HTTP_CLIENT.request(method, _url(path), headers=_headers(token or None),
                                        params=params, json=json)
            break
        except httpx.ConnectError as e:
            last_err = e
            continue
        except httpx.TimeoutException as e:
            last_err = e
            continue
        except Exception as e:  # noqa: BLE001
            return {"error": True, "message": f"调用主服务异常：{type(e).__name__}: {e}"}
    else:
        # 两次都是网络层错误，仍未拿到响应
        if isinstance(last_err, httpx.ConnectError):
            return {"error": True,
                    "message": "主服务未启动或不可达（127.0.0.1:8081），请先启动 Java 研席主服务。"}
        return {"error": True, "message": "调用主服务超时（>10s），请稍后重试。"}

    # token 过期/失效：自动登录场景下放掉旧 token 重试一次
    if resp.status_code == 401 and used_auto:
        try:
            from app.auth import invalidate_token, get_token
            invalidate_token()
            token2 = get_token(force=True)
        except Exception as e:
            return {"error": True, "message": f"token 失效且自动重登失败：{type(e).__name__}: {e}"}
        try:
            resp = _HTTP_CLIENT.request(method, _url(path), headers=_headers(token2),
                                        params=params, json=json)
        except Exception as e:  # noqa: BLE001
            return {"error": True, "message": f"自动重登后调用主服务异常：{type(e).__name__}: {e}"}

    if resp.status_code >= 400:
        return _err(resp.status_code, resp.text)
    return resp.json()


def get(path: str, *, token: str | None = None, params: dict | None = None) -> dict:
    return _request("GET", path, token=token, params=params)


def post(path: str, *, token: str | None = None, json: dict | None = None) -> dict:
    return _request("POST", path, token=token, json=json)

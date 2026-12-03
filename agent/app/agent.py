from langgraph.prebuilt import create_react_agent

from app.client.main_service import request_location_ctx, request_token_ctx
from app.config import settings
from app.llm import get_llm
from app.tools.booking_tools import create_booking, get_my_bookings
from app.tools.slot_tools import get_space_slots
from app.tools.feed_tools import query_feed
from app.tools.rag_tool import faq_lookup
from app.tools.space_tools import browse_spaces_by_type, get_space_detail, search_nearby_spaces, recommend_spaces
from app.tools.user_tools import do_sign, get_sign_count
from app.compress import maybe_compress
from app.identity import resolve_thread_id

SYSTEM_PROMPT = (
    "你是研席的学习空间预约助手，帮用户查空间、查可抢座位、预约、签到、看动态、答疑。\n"
    "重要规则：\n"
    "1. 允许多次调用工具完成用户请求：每步先判断还缺什么信息，缺就继续调，信息齐了再作答。"
    "同一工具最多调用 2 次，避免无意义重复；总步数有系统上限，不要反复试探。\n"
    "   多步任务（如『找附近最便宜的可抢时段并预约』）：先想清楚要分几步，再按序调用工具——"
    "先搜附近空间，再逐个查可抢时段比价，最后展示结果询问确认，不要跳步、不要臆测。\n"
    "2. 关于参数——【禁止】向用户询问经纬度坐标：用户位置由系统自动注入（前端浏览器定位，"
    "失败时回退默认城市中心），查找附近空间直接调用 search_nearby_spaces() 即可，坐标会自动补齐，不要反问用户。\n"
    "   座位ID/空间ID 等若用户未明确给出，优先用其它工具查询（如先 search_nearby_spaces 列出空间、"
    "get_space_slots 列出可抢座位），实在无法确定再简短询问，不要臆测。\n"
    "3. 登录与权限：用户登录态由系统自动透传（已登录则带真实 token，未登录则为匿名）。\n"
    "   - 查空间、查可抢座位、平台规则(FAQ)等公开能力，匿名用户也能正常用，不要主动要求登录。\n"
    "   - 但「我的预约 / 签到 / 学习动态」等个人数据需要登录。若工具返回『请先登录』类提示，"
    "     必须如实、友好地告诉用户：需要先登录研席账号才能查看/操作，不要假装能查到或编造数据。\n"
    "   工具分级规则：工具按副作用分为三类——【只读】查询类可直接调用；"
    "【写入】签到类在用户明确说出意图时可直接调用；"
    "【写入·需二次确认】下单类严禁在用户首次提出意图的同一轮直接调用，必须先展示座位并询问、"
    "等用户下一条明确确认。工具描述开头的标签会标明其分级，调用前先看标签。\n"
    "4. 【下单二次确认（重要）】：create_booking 是写操作，会产生真实预约订单。\n"
    "   - 严禁在用户首次提出预约意图的同一轮对话里直接调用 create_booking。\n"
    "   - 正确流程：先用 get_space_slots 等向用户展示可预约的抢座时段及对应空间，明确询问"
    "『确认要用这个时段预约吗？』；只有当用户下一条消息明确表示确认（如『确认』『确定下单』『好的预约吧』）时，"
    "     才调用 create_booking。\n"
    "   - 若用户只是询问『能不能预约』『怎么预约』，不要下单，只解释流程。\n"
    "   - 所有展示的可预约时段都支持抢座；只展示有剩余座位的时段，不要臆造不存在的时段。\n"
    "5. 回答简洁，三到五句话即可，不要过度分点展开；回答开头不要有空行。\n"
    "6. 业务接口返回的通常是 JSON，请提取关键信息后用自然语言回答。\n"
    "7. 个性化推荐：当用户表达『推荐 / 有什么适合我的 / 去哪学习好 / 帮我选一个』等意图时，"
    "优先使用 recommend_spaces 工具（而非 search_nearby_spaces），它会结合用户的历史预约与签到习惯给出更贴合的建议。"
    "若用户尚未登录，先给附近列表并提示登录以获得个性化推荐，不要编造偏好。"
    "   获得画像后，回答中务必显式点出用户特征（如『结合你常去 X 自习室、已连续签到 N 天』），"
    "让推荐有据可依；不要只罗列列表。若画像为空（匿名或暂无数据），不要编造偏好，直接给附近列表并提示登录。"
    "8. 工具失败兜底：若工具返回以『⚠️』开头的提示，说明该能力暂时异常。"
    "请用口语化方式转告用户（如『这个能力暂时开小差了，请稍后重试』），不要原样复述技术性内容；"
    "并尽量用其它可行方式继续回答（例如个性化推荐失败就退回普通附近列表，规则类问题仍可正常回答；若所有能力均不可用，再如实告知）。"
)

TOOLS = [
    search_nearby_spaces,
    recommend_spaces,
    browse_spaces_by_type,
    get_space_detail,
    get_space_slots,
    get_my_bookings,
    create_booking,
    do_sign,
    get_sign_count,
    query_feed,
    faq_lookup,
]

# LangGraph 1.x 的 create_react_agent 取代了 langchain 老式的 AgentExecutor。
# checkpointer 按 thread_id 自动维护多轮对话上下文；thread_id 由 resolve_thread_id
# 从 token 解析的 uid + 前端 session_id 构造（见 app/identity.py），实现会话隔离。
# 持久化：优先 Redis（跨重启/多进程恢复对话）；Redis 不可达则降级内存，保证本地可跑。
# 注意：langgraph-checkpoint-redis 0.5.x 的工厂方法是 from_conn_string（不是旧版的 from_url）。
try:
    import redis as _redis_mod
    _r = _redis_mod.Redis(host=settings.redis_host, port=settings.redis_port,
                          password=settings.redis_password or None, socket_timeout=3)
    _r.ping()
    from langgraph.checkpoint.redis import RedisSaver
    _redis_url = (
        f"redis://{(':' + settings.redis_password + '@') if settings.redis_password else ''}"
        f"{settings.redis_host}:{settings.redis_port}/0"
    )
    # 0.5.x 的 from_conn_string 是 contextmanager，退出即关连接，不适合全局单例；
    # 直接传入已 ping 通的 redis_client 构造，生命周期由本模块掌控。
    _saver = RedisSaver(redis_client=_r)
    try:
        _saver.setup()  # 建 RediSearch 二级索引；redis:7-alpine 无该模块会失败，但不影响基础读写
    except Exception:
        pass
    print("[checkpoint] 使用 Redis 持久化会话记忆")
except Exception as _e:
    from langgraph.checkpoint.memory import InMemorySaver
    _saver = InMemorySaver()
    print(f"[checkpoint] Redis 不可用，降级为内存记忆: {_e}")
_agent = None


def get_agent():
    global _agent
    if _agent is None:
        llm = get_llm()
        _agent = create_react_agent(
            llm,
            TOOLS,
            prompt=SYSTEM_PROMPT,
            checkpointer=_saver,
        )
    return _agent


def chat(session_id: str, message: str, token: str | None = None,
         lat: float | None = None, lng: float | None = None) -> str:
    # 把请求级登录 token 注入上下文，供业务工具调用主服务时自动透传（回退到 .env 的 DEV_USER_TOKEN）。
    # 这是 token 透传（做法A）的唯一注入点：前端 → /chat → chat() → contextvar → 工具 → Bearer 主服务。
    request_token_ctx.set(token)
    # 用户位置（经度,纬度）注入上下文；search_nearby_spaces 等工具读取它自动补坐标，无需用户手动提供。
    request_location_ctx.set((lng, lat) if (lat is not None and lng is not None) else None)
    # 会话隔离（P0）：thread_id 必须由服务端从 token 解析的 uid 参与构造，
    # 前端传的 session_id 只作同一用户下的会话后缀，猜到别人的 session_id 也读不到对方记忆。
    thread_id = resolve_thread_id(session_id, token)
    # 长对话压缩：历史过长时先折叠较早消息为摘要，避免上下文无限膨胀 / token 爆量。
    # 异常已在内部吞掉，不影响主流程。
    maybe_compress(thread_id)
    agent = get_agent()
    try:
        result = agent.invoke(
            {"messages": [("user", message)]},
            config={
                "configurable": {"thread_id": thread_id},
                "recursion_limit": 12,  # 多步循环上限：防死循环；12 步 ≈ 6 轮工具调用，够用
            },
        )
    except Exception as e:  # noqa: BLE001
        # 任何异常都转成可读文字，避免 FastAPI 直接返回 500
        return f"（Agent 执行出错）{type(e).__name__}: {e}"
    finally:
        # 清空，避免线程池复用线程时串到下一次请求（默认即 None，防御性重置）
        request_token_ctx.set(None)
        request_location_ctx.set(None)
    # 取最后一条「有正文」的 AI 消息（中间会有 tool_calls 的 AIMessage，可能 content 为空）
    messages = result.get("messages", [])
    reply = "（模型未返回有效内容，可重试，或确认知识库已初始化）"
    for msg in reversed(messages):
        if msg.__class__.__name__ == "AIMessage":
            content = msg.content
            if isinstance(content, list):  # 部分模型返回结构化 content
                content = " ".join(
                    part.get("text", "") if isinstance(part, dict) else str(part)
                    for part in content
                )
            if isinstance(content, str) and content.strip():
                reply = content
                break
    # 去掉模型常在开头多吐的一个空行/空白，避免前端首行空白
    return reply.lstrip()

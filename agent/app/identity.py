"""会话身份绑定：把前端传来的 session_id 升级为「带用户身份的 thread_id」。

背景（P0 越权漏洞）：
  原实现直接把前端传的 session_id 当 LangGraph thread_id，RedisSaver 按它存整段对话。
  谁猜到/拿到别人的 session_id，就能读到对方的 checkpoint（含「我的预约」等个人数据）。

修复原则：
  thread_id 必须由服务端从 token 解析出的 uid 参与构造，前端 session_id 只作为
  「同一用户下区分多个会话」的后缀，无法单独定位别人的对话。

  - 已登录：thread_id = u:{uid}:{session_id}
      不同用户即使用相同 session_id，uid 不同 → 天然隔离；
      同一用户换设备/换浏览器，只要 uid 相同仍可续接（若 session_id 也一致）。
  - 匿名：thread_id = anon:{session_id}
      匿名态没有个人数据（需登录的工具一律返回「请先登录」），不构成越权；
      且前端 session_id 是 sessionStorage 里的随机值（u-xxxxxx），难以枚举。
      登录后再带 token 时 thread_id 切换为 u:{uid}:...，匿名历史不会混入登录态。

uid 解析优先级：
  1) 内存缓存 token→uid（TTL 30min），避免每条消息都打主服务；
  2) Redis HGETALL login:token:{token} 取 id（主服务登录时写入的 UserDTO hash）；
  3) 兜底调 /user/me（token 透传）。三者都失败则该 token 视为无效匿名。
"""
import time

from app.config import settings

_TOKEN_UID: dict[str, tuple[str, float]] = {}   # token -> (uid, expire_ts)
_UID_TTL = 30 * 60                              # 30 分钟，与主服务 token 续期周期对齐


def _redis():
    try:
        import redis
        return redis.Redis(
            host=settings.redis_host, port=settings.redis_port,
            password=settings.redis_password or None,
            socket_timeout=3, decode_responses=True,
        )
    except Exception:
        return None


def _uid_from_redis(token: str) -> str | None:
    """从主服务写入的 login:token:{token} hash 里取 id（最快，零 HTTP）。"""
    r = _redis()
    if r is None:
        return None
    try:
        h = r.hgetall("login:token:" + token)
        uid = h.get("id")
        return str(uid) if uid else None
    except Exception:
        return None


def _uid_from_api(token: str) -> str | None:
    """兜底：调主服务 /user/me 拿 id。"""
    try:
        from app.profile import get_user_id
        return get_user_id(token)
    except Exception:
        return None


def resolve_uid(token: str | None) -> str | None:
    """从 token 解析服务端可信 uid；无效/匿名返回 None。带 TTL 缓存。"""
    if not token:
        return None
    now = time.time()
    hit = _TOKEN_UID.get(token)
    if hit and hit[1] > now:
        return hit[0]
    uid = _uid_from_redis(token) or _uid_from_api(token)
    if uid:
        _TOKEN_UID[token] = (uid, now + _UID_TTL)
    return uid


def _safe_suffix(session_id: str | None) -> str:
    """只保留安全字符，避免前端传入的 session_id 注入奇怪内容影响 key。"""
    s = (session_id or "default").strip()
    return "".join(c for c in s if c.isalnum() or c in "-_") or "default"


def resolve_thread_id(session_id: str | None, token: str | None) -> str:
    """生成服务端可信的 thread_id。同一 (uid, session_id) 稳定复现。"""
    uid = resolve_uid(token)
    if uid:
        return f"u:{uid}:{_safe_suffix(session_id)}"
    return f"anon:{_safe_suffix(session_id)}"


def clear_cache() -> None:
    """测试用：清空 token→uid 缓存。"""
    _TOKEN_UID.clear()

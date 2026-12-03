"""用户画像（轻量级、非侵入）：基于主服务既有接口构建并持久化到 Redis，
让 Agent 记住「这个用户常去哪些空间、签到习惯如何」，从而给出个性化推荐。

设计：
- 身份识别：调主服务 /user/me（token 透传）拿 userId，不解析 token、不改主服务。
- 偏好来源：/booking/list（历史预约的空间名）→ 体现「常去哪」；/user/checkin/count（连续签到）→ 体现「到店习惯」。
- 存储：Redis `agent:profile:{user_id}`（JSON，7 天 TTL）；VM Redis 不可达时降级为进程内字典。
- 更新：懒重建——token→uid 短期缓存 + 未超过 max_age 则复用，避免每条消息都打主服务。
"""
import json
import time

from app.client.main_service import get, request_token_ctx
from app.config import settings

_PROFILE_TTL = 7 * 24 * 3600  # 7 天
_MEM_PROFILES: dict = {}      # 降级用（VM Redis 不可达时进程内缓存）
_TOKEN_UID: dict = {}         # token → userId 短期缓存，避免每次都打 /user/me


def _redis():
    try:
        import redis
        return redis.Redis(
            host=settings.redis_host, port=settings.redis_port,
            password=settings.redis_password or None,
            socket_timeout=5, decode_responses=True,
        )
    except Exception:
        return None


def _key(user_id: str) -> str:
    return f"agent:profile:{user_id}"


def get_user_id(token: str | None):
    """调 /user/me 拿当前用户 id；匿名(token 为空)或失败返回 None。"""
    if not token:
        return None
    resp = get("/user/me", token=token)
    if isinstance(resp, dict) and not resp.get("error"):
        data = resp.get("data") or {}
        uid = data.get("id") or data.get("userId")
        if uid:
            return str(uid)
    return None


def get_profile(user_id: str):
    if not user_id:
        return None
    r = _redis()
    if r is not None:
        try:
            raw = r.get(_key(user_id))
            if raw:
                return json.loads(raw)
        except Exception:
            pass
    return _MEM_PROFILES.get(user_id)


def save_profile(user_id: str, profile: dict) -> None:
    if not user_id:
        return
    profile["updated_at"] = int(time.time())
    r = _redis()
    if r is not None:
        try:
            r.set(_key(user_id), json.dumps(profile, ensure_ascii=False), ex=_PROFILE_TTL)
            return
        except Exception:
            pass
    _MEM_PROFILES[user_id] = profile


def build_profile(token: str):
    """从主服务拉取并重建用户画像。返回 profile dict 或 None（匿名/失败）。"""
    user_id = get_user_id(token)
    if not user_id:
        return None
    _TOKEN_UID[token] = user_id
    profile = {"user_id": user_id, "booked_spaces": [], "sign_streak": 0}
    # 1) 历史预约 → 常去的空间（取最近 10 条）
    try:
        resp = get("/booking/list", token=token)
        if isinstance(resp, dict) and not resp.get("error"):
            items = resp.get("data") or []
            spaces = []
            for b in items[:10]:
                if isinstance(b, dict):
                    sid = b.get("spaceId") or b.get("space_id")
                    sname = b.get("spaceName") or b.get("space_name") or b.get("slotTitle")
                    if sid and sname:
                        spaces.append({"id": str(sid), "name": sname})
            profile["booked_spaces"] = spaces
    except Exception:
        pass
    # 2) 连续签到天数 → 到店习惯
    try:
        resp = get("/user/checkin/count", token=token)
        if isinstance(resp, dict) and not resp.get("error"):
            cnt = resp.get("data")
            if isinstance(cnt, int):
                profile["sign_streak"] = cnt
    except Exception:
        pass
    save_profile(user_id, profile)
    return profile


def get_or_build_profile(token: str | None, max_age: int = 3600):
    """已登录时返回画像；token→uid 缓存命中且画像未过期则零额外 HTTP，否则重建。匿名返回 None。"""
    if not token:
        return None
    uid = _TOKEN_UID.get(token)
    if uid:
        p = get_profile(uid)
        now = int(time.time())
        if p and (now - p.get("updated_at", 0)) < max_age:
            return p
    user_id = get_user_id(token)
    if not user_id:
        return None
    _TOKEN_UID[token] = user_id
    p = get_profile(user_id)
    now = int(time.time())
    if p and (now - p.get("updated_at", 0)) < max_age:
        return p
    return build_profile(token)

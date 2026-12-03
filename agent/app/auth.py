"""Agent 自动登录：业务接口需要登录态时，自行走主服务真实登录接口拿 token 并缓存，
彻底免去人工粘贴 token。

原理（与主服务登录流程完全对齐）：
  1. POST /user/code?phone=DEV_PHONE  → 主服务生成 6 位验证码写入 VM Redis 的 login:code:<phone>（5min 有效）
  2. Agent 直连 VM Redis 读出该验证码
  3. POST /user/login {phone, code}   → 主服务校验后生成 32 位 token，写入 Redis 的 login:token:<token>（30min）
  4. 后续业务请求把裸 token 放进 authorization 头；主服务 RefreshTokenInterceptor 每次访问都会续期。

token 过期/失效时，由防腐层 main_service 检测到 401 后调用 invalidate_token() 并重试一次（重新登录）。
"""
import time

import httpx
import redis

from app.config import settings

_token: str | None = None
_token_ts: float = 0.0
_redis = None


def _get_redis():
    global _redis
    if _redis is None:
        _redis = redis.Redis(
            host=settings.redis_host,
            port=settings.redis_port,
            password=settings.redis_password or None,
            socket_timeout=5,
            decode_responses=True,
        )
    return _redis


def _send_code(phone: str) -> None:
    # 公开接口，无需登录；main_service_url 已去掉 /api 前缀，直接是 8081 根
    url = settings.main_service_url + "/user/code"
    r = httpx.post(url, params={"phone": phone}, timeout=8)
    r.raise_for_status()


def _read_code(phone: str) -> str | None:
    return _get_redis().get("login:code:" + phone)


def _login(phone: str, code: str) -> str:
    url = settings.main_service_url + "/user/login"
    r = httpx.post(url, json={"phone": phone, "code": code}, timeout=8)
    r.raise_for_status()
    tok = r.json().get("data")
    if not tok:
        raise RuntimeError(f"登录接口未返回 token：{r.text[:120]}")
    return tok


def get_token(force: bool = False) -> str:
    """返回有效 token；必要时自动登录。force=True 时强制重新登录。"""
    global _token, _token_ts
    now = time.time()
    if not force and _token and (now - _token_ts) < settings.token_max_age:
        return _token
    phone = settings.dev_phone
    if not phone:
        raise RuntimeError("未配置 DEV_PHONE，无法自动登录；请在 .env 配置开发用手机号。")
    _send_code(phone)
    code = _read_code(phone)
    if not code:
        raise RuntimeError(
            "无法从 VM Redis 读取验证码，请确认 VM 已启动且 Redis 可达（检查 .env 的 REDIS_*）。"
        )
    _token = _login(phone, code)
    _token_ts = now
    return _token


def invalidate_token() -> None:
    """token 失效时调用，下次 get_token 会重新登录。"""
    global _token, _token_ts
    _token = None
    _token_ts = 0.0

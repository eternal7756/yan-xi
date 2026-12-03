"""P0 会话越权修复的独立验证脚本。

运行：./.venv/Scripts/python.exe -m tests.test_identity
验证点：
  1. 不同 token（不同 uid）用相同 session_id → thread_id 不同（核心隔离）
  2. 同一 uid 同一 session_id → thread_id 稳定复现（续接历史）
  3. token→uid 命中缓存时不再打 Redis/HTTP（用 monkeypatch 计数验证）
  4. 前端伪造/注入字符的 session_id 被清洗
  5. 匿名 token 为空 → anon 命名空间，与登录态天然隔离
"""
import sys
import time

from app import identity


def check(name, cond, detail=""):
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + (f"  {detail}" if detail else ""))
    if not cond:
        check.failed += 1


check.failed = 0

# 用 monkeypatch 替换两个 uid 来源，避免依赖真实 Redis/主服务
_calls = {"redis": 0, "api": 0}


def fake_redis(token):
    _calls["redis"] += 1
    return {"alice": "1001", "bob": "1002"}.get(token)


def fake_api(token):
    _calls["api"] += 1
    return {"carol": "1003"}.get(token)


identity._uid_from_redis = fake_redis
identity._uid_from_api = fake_api
identity.clear_cache()

# 1) 不同用户同 session_id 必须隔离
sid = "victim-session-001"
t_alice = identity.resolve_thread_id(sid, "alice")
t_bob = identity.resolve_thread_id(sid, "bob")
t_carol = identity.resolve_thread_id(sid, "carol")
check("不同 uid + 相同 sid → thread_id 互不相同",
      len({t_alice, t_bob, t_carol}) == 3,
      f"alice={t_alice} bob={t_bob} carol={t_carol}")
check("thread_id 含服务端解析的 uid",
      t_alice == "u:1001:victim-session-001",
      t_alice)

# 2) 稳定复现（续接历史）
check("同 uid + 同 sid 稳定复现",
      identity.resolve_thread_id(sid, "alice") == t_alice)

# 3) 缓存命中不再打数据源
redis_before = _calls["redis"]
api_before = _calls["api"]
for _ in range(20):
    identity.resolve_thread_id(sid, "alice")
check("token→uid 缓存命中，零额外数据源调用",
      _calls["redis"] == redis_before and _calls["api"] == api_before,
      f"redis {redis_before}→{_calls['redis']}, api {api_before}→{_calls['api']}")

# 4) 非法 session_id 清洗
dirty = identity.resolve_thread_id("abc<>;/../../etc", "alice")
check("前端 session_id 注入字符被清洗",
      dirty == "u:1001:abcetc",
      dirty)

# 5) 匿名与登录态隔离
t_anon = identity.resolve_thread_id(sid, None)
check("匿名与登录态命名空间不同",
      t_anon == "anon:victim-session-001" and t_anon != t_alice,
      t_anon)

# 6) 无效 token 视为匿名
t_bad = identity.resolve_thread_id(sid, "nobody")
check("无效 token 降级为匿名，不冒用他人 uid",
      t_bad == t_anon,
      t_bad)

# 7) 缓存过期后重新解析（把过期时间改到过去）
identity._TOKEN_UID["alice"] = ("1001", time.time() - 1)
redis_before = _calls["redis"]
identity.resolve_thread_id(sid, "alice")
check("缓存过期后重新解析 uid",
      _calls["redis"] == redis_before + 1,
      f"redis calls {redis_before}→{_calls['redis']}")

print("\n" + ("全部通过" if check.failed == 0 else f"{check.failed} 项失败"))
sys.exit(1 if check.failed else 0)

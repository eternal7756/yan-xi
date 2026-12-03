"""轻量级滑动窗口限流（内存实现，单进程 Agent 足够）。

双维度防护：
- 按 client IP：防止单一来源整体刷接口（防滥用）。
- 按 session_id：防止同一会话前端连点 / 重试风暴刷爆 LLM 额度。

说明：内存实现不跨多 worker 共享。若将来以多进程/多副本部署，
请把 self._windows 换成 Redis（项目已有 Redis 连接，可平滑替换）。
"""
import threading
import time
from collections import defaultdict, deque


class RateLimiter:
    def __init__(self):
        # key = (标识, 窗口秒数) -> 时间 deque
        self._windows = defaultdict(deque)
        self._lock = threading.Lock()

    def allow(self, key: str, limit: int, window: int) -> bool:
        """在 window 秒窗口内允许 limit 次；超出返回 False。"""
        k = (key, window)
        now = time.time()
        with self._lock:
            dq = self._windows[k]
            while dq and now - dq[0] > window:
                dq.popleft()
            if len(dq) >= limit:
                return False
            dq.append(now)
            return True

    def retry_after(self, key: str, window: int) -> float:
        """返回还需等待多少秒（秒）才能再次放行；无需等待返回 0。"""
        k = (key, window)
        with self._lock:
            dq = self._windows[k]
            if not dq:
                return 0.0
            return max(0.0, window - (time.time() - dq[0]))


limiter = RateLimiter()

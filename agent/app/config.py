import os

from dotenv import load_dotenv

load_dotenv()


class Settings:
    zhipu_api_key: str = os.getenv("ZHIPU_API_KEY", "")
    zhipu_base_url: str = os.getenv("ZHIPU_BASE_URL", "https://open.bigmodel.cn/api/paas/v4")
    # RAG 两段式检索：向量召回后是否用 rerank 精排（默认开；失败自动降级纯向量）
    use_rerank: bool = os.getenv("USE_RERANK", "true").lower() in ("true", "1", "yes")
    main_service_base_url: str = os.getenv("MAIN_SERVICE_BASE_URL", "http://127.0.0.1:8081")
    main_service_api_prefix: str = os.getenv("MAIN_SERVICE_API_PREFIX", "")
    dev_user_token: str = os.getenv("DEV_USER_TOKEN", "")

    # 自动登录（免手动填 token）：用固定开发手机号走验证码登录，
    # 验证码由主服务写入 Redis(yanxi-redis 容器) 的 login:code:<phone>，Agent 直接读出来换 token。
    dev_phone: str = os.getenv("DEV_PHONE", "")
    redis_host: str = os.getenv("REDIS_HOST", "127.0.0.1")
    redis_port: int = int(os.getenv("REDIS_PORT", "6379"))
    redis_password: str = os.getenv("REDIS_PASSWORD", "root")
    # token 缓存有效期（秒）。主服务 token 本身 30min，且每次带 token 访问会被续期；
    # 这里留 25min 安全余量触发一次重登，真正过期由防腐层 401 重试兜底。
    token_max_age: int = int(os.getenv("TOKEN_MAX_AGE", "1500"))

    # 本地调试开关：是否允许「匿名请求自动登录成开发账号」？
    # 默认 False —— 未登录（前端未带 token）的终端用户访问需登录的接口时，
    # 不再偷偷用 DEV_PHONE 顶替，而是如实返回主服务的 401，由工具转成「请先登录」提示。
    # 仅在你本地想免登录自测「我的预约/签到」等个人能力时，临时置为 true。
    dev_autologin: bool = os.getenv("DEV_AUTOLOGIN", "false").lower() in ("1", "true", "yes")

    # 默认城市中心（杭州·拱宸桥/运河商圈，取自空间种子数据的密集簇中心）。
    # 当用户未授权/无法获取浏览器定位时，查找附近空间工具以此为中心兜底，避免反问用户坐标。
    default_lng: float = float(os.getenv("DEFAULT_LNG", "120.150"))
    default_lat: float = float(os.getenv("DEFAULT_LAT", "30.322"))

    # 长对话摘要压缩：历史 messages 条数超过 compress_threshold 时，
    # 把较早历史压成摘要、仅保留最近 compress_keep 条完整消息（详见 app/compress.py）。
    compress_threshold: int = int(os.getenv("COMPRESS_THRESHOLD", "24"))
    compress_keep: int = int(os.getenv("COMPRESS_KEEP", "8"))

    # 限流 / 防滥用（滑动窗口，内存实现，单进程足够）：
    # - 按 client IP：每 rl_ip_window 秒最多 rl_ip_limit 次（防整体刷接口）；
    # - 按 session_id：每 rl_session_window 秒最多 rl_session_limit 次（防同会话连点/重试风暴）。
    rl_ip_limit: int = int(os.getenv("RL_IP_LIMIT", "40"))
    rl_ip_window: int = int(os.getenv("RL_IP_WINDOW", "60"))
    rl_session_limit: int = int(os.getenv("RL_SESSION_LIMIT", "1"))
    rl_session_window: int = int(os.getenv("RL_SESSION_WINDOW", "2"))

    @property
    def main_service_url(self) -> str:
        return self.main_service_base_url.rstrip("/") + self.main_service_api_prefix.rstrip("/")


settings = Settings()

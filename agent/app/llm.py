from langchain_community.chat_models import ChatZhipuAI

from app.config import settings


class FastChatZhipuAI(ChatZhipuAI):
    """在 ChatZhipuAI 基础上关闭 GLM-4.5-flash 的「思考模式」。

    为什么要关：
    1. GLM-4.5-flash 是推理模型，思考 token 会让单步耗时从 ~1s 涨到 ~9s，
       在 tool-calling 循环里（本项目 FAQ 场景会被连调多次）会被放大到几十秒。
    2. 思考模式下，工具调用轮次的 content 常为空（正文跑到 reasoning_content 里），
       导致 Agent 最终回复为空。关掉后 content 稳定有值。
    实测：同一问题 9.2s(带思考) -> 1.0s(关闭思考)。
    """

    @property
    def _default_params(self) -> dict:
        params = super()._default_params
        params["thinking"] = {"type": "disabled"}
        return params


def get_llm(temperature: float = 0.3, max_tokens: int = 2048):
    return FastChatZhipuAI(
        model="glm-4.5-flash",
        api_key=settings.zhipu_api_key,
        temperature=temperature,
        max_tokens=max_tokens,
        # 智谱免费 API 偶发慢/限流：单次请求上限 90s（前端/BFF 超时均为 120s，留余量），
        # 失败自动重试 2 次，避免偶发网络抖动直接变成「开小差」。
        max_retries=2,
        request_timeout=90,
    )

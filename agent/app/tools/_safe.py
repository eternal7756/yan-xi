"""工具安全包装：让任意工具内部异常都返回统一友好文案，而不是把 traceback 暴露给 LLM
或导致 Agent 崩溃。

实现：用 functools.wraps 在原函数外层包一层 try/except，工具运行时任何异常都会被捕获并
返回 _FAIL_MSG；再用原生 @tool 装饰（wraps 保留了原函数的签名与 docstring，
因此 args schema / description 不变）。这样不依赖 langchain 各版本对 handle_tool_error 的支持差异，
是最稳妥的兜底方式。

注意：业务类错误（如主服务 4xx/5xx）已在 main_service 防腐层被转成友好 dict，
经 data() 返回给 LLM，不会触发本装饰器；本装饰器主要兜住工具自身的逻辑异常、
retriever 未初始化、意外的解析错误等。
"""
from functools import wraps

from langchain_core.tools import tool

_FAIL_MSG = (
    "⚠️ 该能力暂时开小差了（工具调用异常）。已为你做降级处理："
    "可稍后重试，或换种问法；公开类问题（附近空间、平台规则）仍可正常问我。"
)


# ---- 工具分级（只读 / 写入 / 写入需确认）----
# 借鉴「工具标注危险等级 + 审批策略」的思路，但落到本项目的业务场景：
#   read  = 只读查询，可放心调用；
#   write = 有副作用但用户说出意图即视为授权（签到）；
#   confirm = 有副作用且必须二次确认（下单，避免误操作产生真实订单）。
# 分级写进工具描述的最前面，模型调用时能直接看到；同时登记到 TOOL_TIERS，
# 便于代码侧检索与测试（不引入新的运行时拦截，保持 ReAct 流程不变）。
TOOL_TIERS: dict[str, str] = {}
_TIER_LABEL = {
    "read":    "[只读] ",
    "write":   "[写入] ",
    "confirm": "[写入·需二次确认] ",
}


def tool_safe(name: str | None = None, tier: str = "read"):
    """替代 @tool 的装饰器：自动捕获工具内部异常，返回友好降级文案。

    新增 tier 参数做工具分级（默认 read）：
      - @tool_safe()                   只读工具
      - @tool_safe(tier="write")       写入工具（用户意图即授权）
      - @tool_safe(tier="confirm")     写入需二次确认工具

    分级标签注入到 docstring 首行（模型可见），并登记到 TOOL_TIERS。
    保留原函数签名作为 args schema。
    """
    if tier not in _TIER_LABEL:
        raise ValueError(f"未知工具分级 {tier!r}，可选：{list(_TIER_LABEL)}")

    def decorator(fn):
        tool_name = name or fn.__name__

        @wraps(fn)
        def safe_fn(*args, **kwargs):
            try:
                return fn(*args, **kwargs)
            except Exception:
                # 任何异常都降级为友好文案，绝不向 LLM 暴露 traceback / 崩溃
                return _FAIL_MSG

        # 分级标签写进描述首行：函数未定义 docstring 时补一句话，避免工具没有描述
        original_doc = fn.__doc__ or f"调用 {tool_name} 工具。"
        safe_fn.__doc__ = _TIER_LABEL[tier] + original_doc.strip()
        TOOL_TIERS[tool_name] = tier
        return tool(name)(safe_fn) if name else tool()(safe_fn)
    return decorator


def tier_of(tool_obj) -> str:
    """取某个工具对象的分级（未登记返回 read）。"""
    return TOOL_TIERS.get(getattr(tool_obj, "name", ""), "read")


def describe_tiers() -> str:
    """生成工具分级清单文本，供提示词/测试使用。"""
    groups = {"read": [], "write": [], "confirm": []}
    for n, t in TOOL_TIERS.items():
        groups[t].append(n)
    return (
        f"只读工具（可直接调用）：{'、'.join(groups['read'])}；"
        f"写入工具（用户说出意图即可调用）：{'、'.join(groups['write'])}；"
        f"写入需确认工具（必须先确认再调用）：{'、'.join(groups['confirm'])}。"
    )

"""长对话历史摘要压缩。

问题：LangGraph 的 checkpointer 会把每一轮完整 messages 无限累积进 Redis/内存，
长会话会导致：① 每次喂给 LLM 的上下文越来越长 → token 成本与限速压力上升；
② 逼近模型上下文窗口上限。

方案：在每次对话入口调用 maybe_compress，读取当前 thread 的历史消息，当消息条数超过
阈值时，把较早的历史先用 LLM 压成一段摘要（SystemMessage），仅保留最近 N 条完整消息，
再硬写回 checkpoint（复制现有 checkpoint 结构、替换 messages 通道、递增版本号、
设置 parent_checkpoint_id）。既保留长期记忆（摘要），又避免上下文无限膨胀。

实现直接用 langgraph checkpointer 的公开 get_tuple/put API（已用 InMemorySaver
验证 round-trip，RedisSaver 同样适用）。两个 saver 都提供同步方法，故同步调用即可，
不触碰事件循环，流式端点也能安全使用。
"""
import copy
import uuid
from datetime import datetime, timezone

from langchain_core.messages import HumanMessage, SystemMessage

from app.config import settings
from app.llm import get_llm

_SUMMARY_INSTRUCTION = (
    "你是学习空间助手的对话压缩器。下面是一段用户与助手的历史对话（可能包含工具调用记录）。\n"
    "请将其压缩成一段简洁的第三人称摘要，必须保留：用户的核心需求与偏好、已确认的关键事实"
    "（如已预约的空间/座位、连续签到天数、常去区域）、以及任何尚未完成的意图。\n"
    "舍弃工具调用的中间细节与技术性内容。不超过 200 字，只输出摘要正文，不要加前缀。"
)


def _transcript(messages):
    """把消息列表转成纯文本，避免把 ToolMessage/tool_calls 直接喂给 GLM（兼容性更好）。"""
    lines = []
    for m in messages:
        role = type(m).__name__.replace("Message", "")
        c = m.content
        if isinstance(c, list):
            c = " ".join(p.get("text", "") for p in c if isinstance(p, dict))
        if isinstance(c, str):
            c = c.strip()
        else:
            c = str(c)
        if c:
            lines.append(f"{role}: {c[:500]}")
    return "\n".join(lines)


def _rewrite(saver, cfg, tup, new_messages):
    new_cp = copy.deepcopy(tup.checkpoint)
    new_cp["id"] = uuid.uuid4().hex
    new_cp["parent_checkpoint_id"] = tup.checkpoint.get("id")
    new_cp["channel_values"]["messages"] = new_messages
    old_ver = new_cp.get("channel_versions", {}).get("messages", 0)
    new_cp["channel_versions"]["messages"] = old_ver + 1
    new_cp["ts"] = datetime.now(timezone.utc).isoformat()
    metadata = tup.metadata or {}
    new_versions = {"messages": new_cp["channel_versions"]["messages"]}
    saver.put(cfg, new_cp, metadata, new_versions)


def maybe_compress(thread_id: str) -> bool:
    """对指定 thread 做历史压缩（如已压缩返回 True）。任何异常都不影响主对话流程。"""
    try:
        # 延迟导入，避免与 app.agent 形成循环依赖（agent 在加载时也 import 本模块）。
        from app.agent import _saver
        cfg = {"configurable": {"thread_id": thread_id, "checkpoint_ns": ""}}
        tup = _saver.get_tuple(cfg)
        if tup is None:
            return False
        msgs = tup.checkpoint.get("channel_values", {}).get("messages", [])
        if len(msgs) <= settings.compress_threshold:
            return False

        keep = msgs[-settings.compress_keep:]
        old = msgs[:-settings.compress_keep]
        if not old:
            return False

        transcript = _transcript(old)
        if not transcript.strip():
            return False

        llm = get_llm()
        summary_msg = llm.invoke(
            [SystemMessage(_SUMMARY_INSTRUCTION), HumanMessage("待压缩对话：\n" + transcript)]
        )
        summary = summary_msg.content if isinstance(summary_msg.content, str) else str(summary_msg.content)
        summary = summary.strip()
        if not summary:
            return False

        new_messages = [SystemMessage(content="[历史对话摘要，供参考]\n" + summary)] + keep
        _rewrite(_saver, cfg, tup, new_messages)
        return True
    except Exception:
        # 压缩是优化项，任何异常都不应影响正常对话
        return False

from app.tools._safe import tool_safe

from app.rag.retriever import get_retriever


@tool_safe()
def faq_lookup(question: str) -> str:
    """当用户询问研席平台的规则、介绍、使用方法（如可抢座位怎么用、怎么核销、签到规则等）时调用。
    question: 用户的规则类问题。返回最相关的知识片段，用于辅助回答。"""
    retriever = get_retriever()
    if retriever is None:
        return "知识库尚未初始化，请先运行 python -m app.rag.ingest 生成向量库。"
    docs = retriever.invoke(question)
    # 引用溯源：每条片段标注来源章节，让模型回答时能带出处、便于用户核对。
    # ingest 按 faq.txt 章节切分，metadata["section"] 就是标题。
    parts = []
    for i, d in enumerate(docs, 1):
        section = d.metadata.get("section", "未知章节")
        parts.append(f"[来源{i}·{section}] {d.page_content}")
    return "\n\n".join(parts)

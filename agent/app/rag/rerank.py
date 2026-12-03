"""智谱 rerank 重排序：对向量召回的候选段落按与问题的真实相关性重新打分排序。

为什么需要：
    向量检索只看「问题向量与段落向量的距离」，相邻章节（如「优惠券说明」vs「如何预约」）
    语义接近时容易排错。rerank 把问题和每段文字**配对送入模型细判**，纠正排序。

设计：
    - 只对向量召回的少量候选（默认 5 段）重排，成本可控，不对全库跑。
    - 失败自动降级返回原向量顺序（保证 RAG 永远可用，rerank 是增强不是依赖）。
"""

import httpx

from app.config import settings

RERANK_URL = "https://open.bigmodel.cn/api/paas/v4/rerank"
RERANK_MODEL = "rerank"


def rerank_documents(query: str, documents: list[str], timeout: float = 15.0) -> list[float] | None:
    """返回每段文档与 query 的相关性分数；失败返回 None（降级信号）。

    返回值顺序与 documents 一一对应（不是排序后顺序），便于调用方按分数重排原始对象。
    """
    if not documents or not settings.zhipu_api_key:
        return None
    try:
        resp = httpx.post(
            RERANK_URL,
            headers={"Authorization": "Bearer " + settings.zhipu_api_key},
            json={
                "model": RERANK_MODEL,
                "query": query,
                "documents": documents,
                "top_n": len(documents),
            },
            timeout=timeout,
        )
        resp.raise_for_status()
        results = resp.json().get("results", [])
        scores = [0.0] * len(documents)
        for item in results:
            idx = item.get("index")
            if isinstance(idx, int) and 0 <= idx < len(scores):
                scores[idx] = float(item.get("relevance_score", 0.0))
        return scores
    except Exception:
        # 限流/网络/格式异常一律降级，绝不阻断主流程
        return None

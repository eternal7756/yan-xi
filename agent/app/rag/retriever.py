import os

from langchain_chroma import Chroma
from langchain_community.embeddings import ZhipuAIEmbeddings
from langchain_core.callbacks import CallbackManagerForRetrieverRun
from langchain_core.documents import Document
from langchain_core.retrievers import BaseRetriever
from pydantic import Field

from app.config import settings

CHROMA_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(__file__))), "chroma_db")
_embed = None


def _get_embed():
    global _embed
    if _embed is None:
        # 显式传入 key，避免依赖 ZHIPUAI_API_KEY(zhipuai 包约定) 与 ZHIPU_API_KEY 命名不一致
        _embed = ZhipuAIEmbeddings(model="embedding-3", api_key=settings.zhipu_api_key)
    return _embed


class RerankRetriever(BaseRetriever):
    """向量召回 top-N → rerank 精排 → 取 top-k。

    向量召回负责「找全」，rerank 负责「排准」——两段式解决相邻章节排序错的问题。
    rerank 失败（限流/网络）自动退回向量原顺序，保证可用性。
    """

    vectorstore: Chroma = Field(...)
    k: int = Field(default=3)
    fetch_k: int = Field(default=5)

    def _get_relevant_documents(
        self, query: str, *, run_manager: CallbackManagerForRetrieverRun | None = None
    ) -> list[Document]:
        # 第一步：向量粗召回（比最终需要的多，给 rerank 留候选）
        candidates = self.vectorstore.similarity_search(query, k=self.fetch_k)
        if len(candidates) <= 1:
            return candidates[: self.k]

        # 第二步：rerank 精排
        from app.rag.rerank import rerank_documents

        scores = rerank_documents(query, [d.page_content for d in candidates])
        if scores is None:
            # 降级：rerank 不可用，返回向量原序
            return candidates[: self.k]

        ranked = sorted(zip(candidates, scores), key=lambda pair: -pair[1])
        return [doc for doc, _ in ranked[: self.k]]


def get_retriever():
    if not os.path.exists(CHROMA_DIR):
        return None
    vectorstore = Chroma(persist_directory=CHROMA_DIR, embedding_function=_get_embed())
    # use_rerank: 默认开启；设 false 可切回纯向量（A/B 对比或降级用）
    if getattr(settings, "use_rerank", True):
        # fetch_k 取 8：候选越全，rerank 越不容易把正确答案漏在候选外
        return RerankRetriever(vectorstore=vectorstore, k=3, fetch_k=8)
    return vectorstore.as_retriever(search_kwargs={"k": 3})

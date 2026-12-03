import os

from langchain_chroma import Chroma
from langchain_community.embeddings import ZhipuAIEmbeddings
from langchain_core.documents import Document

from app.config import settings

BASE = os.path.dirname(os.path.dirname(os.path.dirname(__file__)))
CHROMA_DIR = os.path.join(BASE, "chroma_db")
DATA_FILE = os.path.join(BASE, "data", "faq.txt")


def load_qa_pairs(path):
    """按「标题+正文」的空行分节切出一个个独立问答对。

    faq.txt 的格式是：一行标题、一行正文、空行分隔。之前用 RecursiveCharacterTextSplitter
    按 500 字符硬切，会把多个章节揉进一条（比如「研席是什么+可抢座位+如何预约」挤在一段），
    向量被平均化后，问「怎么预约」反而召不回「如何预约」那段。按章节切，每条是一个
    完整的问答对，检索精准度大幅提升。
    """
    with open(path, encoding="utf-8") as f:
        blocks = [b.strip() for b in f.read().split("\n\n") if b.strip()]
    docs = []
    for b in blocks:
        # 标题与正文合并成一条；metadata 单独记标题，便于溯源
        lines = [ln.strip() for ln in b.split("\n") if ln.strip()]
        if not lines:
            continue
        title = lines[0]
        content = " ".join(lines)
        docs.append(Document(page_content=content, metadata={"source": os.path.basename(path), "section": title}))
    return docs


def build_index():
    """重建向量库：先清空旧集合再写入，保证幂等。

    坑：Chroma.from_documents() 是「追加」不是「覆盖」——如果目录里已有旧集合，
    它会往里继续塞新文档。改了 faq.txt 后重复跑 ingest，旧的过期内容（如旧的
    「预约即下单」流程）会和新的混在一起，检索时答出互相矛盾的内容。
    所以必须先 delete_collection 再重建。
    """
    chunks = load_qa_pairs(DATA_FILE)
    embed = ZhipuAIEmbeddings(model="embedding-3", api_key=settings.zhipu_api_key)

    vectorstore = Chroma(persist_directory=CHROMA_DIR, embedding_function=embed)
    try:
        vectorstore.delete_collection()
    except Exception:
        pass  # 首次构建时集合不存在，忽略
    Chroma.from_documents(chunks, embedding=embed, persist_directory=CHROMA_DIR)
    print(f"已重建向量库：{len(chunks)} 段（旧数据已清空），存入 {CHROMA_DIR}")


def main():
    build_index()


if __name__ == "__main__":
    main()

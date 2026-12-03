# 研席 AI Agent 服务镜像
FROM python:3.13-slim

WORKDIR /app

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

# 依赖清单单独一层：依赖不变时命中缓存，改代码不用重装依赖
COPY requirements.txt .
# 阿里云源：官方 PyPI 在国内太慢，清华源缺 langchain 1.x，阿里云源版本齐全且快
RUN pip install --no-cache-dir -r requirements.txt -i https://mirrors.aliyun.com/pypi/simple/

# 应用代码常变，放后面
COPY app/ ./app/
COPY static/ ./static/

# RAG 知识库：源文档 + 向量库必须打进镜像，否则容器里的 Agent
# 启动时 get_retriever() 找不到 chroma_db，FAQ 问答会降级为空。
# 注意 .dockerignore 里不能再排除这两个目录。
COPY data/ ./data/
COPY chroma_db/ ./chroma_db/

EXPOSE 8000

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]

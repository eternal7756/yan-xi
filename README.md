# 研席 · 共享学习空间预约平台

一个从零搭建的完整项目：用户可以在线找自习室、抢热门时段的座位、支付、签到、发动态；还能直接用**自然语言问 AI 助手**"附近有啥座位""帮我看看我的预约"，AI 会自己去查业务数据回答。

## 主要功能

| 功能 | 用户能干什么 |
|---|---|
| 找空间 | 按位置找附近自习室（5 公里内按距离排序）、按类型筛选、看详情 |
| 抢座 | 热门时段限量放号，抢座成功后 10 分钟内要付款，超时自动取消并释放座位 |
| 签到 | 每天签到，统计连续签到天数 |
| 动态 | 关注别人、点赞、看关注的人发的动态 |
| AI 助手 | 用自然语言查空间、查券、查预约、签到、问规则；复杂的下单会二次确认 |

## 技术亮点（面试重点）

**后端**
- **高并发抢座不超卖**：用 Redis + Lua 脚本原子校验库存和"一人一时段"，异步落库，数据库唯一索引兜底。
- **完整的支付状态机**：抢座 → 待支付 → 已支付 → 已核销；10 分钟不付款走 RabbitMQ 死信队列自动关单、回滚库存；支付和关单同时发生用状态比对保证不出错。
- **附近搜索**：Redis GEO 存坐标，按距离排序。
- **动态推送**：事务发件箱 + 后台定时推送到粉丝收件箱，不阻塞主流程。
- **数据库优化**：给动态评论加了联合索引，10 万条数据查询从 116ms 降到 1.75ms。

**AI 助手**
- **BFF 旁路架构**：浏览器 → Java 后端 → Python Agent → 业务接口，AI 用真实登录身份调业务接口，不越权。
- **工具分级**：11 个工具按副作用分三档（只读 / 写入 / 需确认），下单必须二次确认，防止 AI 乱操作。
- **会话隔离**：对话记录按登录身份隔离，猜到别人的会话编号也看不到对方对话。
- **RAG 问答**：知识库存进向量库，两段式检索（向量召回 + rerank 精排），回答标注引用来源；40 条评测题验证检索质量，召回保持 100% 的同时 MRR 从 0.91 提升到 0.95。

**工程**
- 全容器化：一条命令启动 Java、Python、前端、Redis、RabbitMQ。
- 有评测集、隔离测试、工具分级测试，可复跑。

## 技术栈

- **后端**：Java 17 / Spring Boot 2.7 / MySQL / MyBatis-Plus
- **缓存与中间件**：Redis（GEO / Bitmap / Stream / Lua）/ RabbitMQ
- **AI**：Python / FastAPI / LangGraph / 智谱 GLM / Chroma
- **前端**：Vue 3 / Vite / TypeScript / Element Plus / Pinia / Vue Router / axios
- **部署**：Docker / Docker Compose / Nginx

## 目录结构

```
.
├── docker-compose.yml    # 一条命令启动全部服务
├── backend/              # Java 主服务（Spring Boot）
│   ├── src/              # 业务代码
│   ├── tests/            # 压测脚本
│   ├── nginx/            # 前端反代配置
│   └── Dockerfile
├── agent/                # Python AI 助手
│   ├── app/              # Agent / 工具 / RAG 代码
│   ├── data/             # 知识库原文
│   ├── chroma_db/        # 向量库（已构建好）
│   ├── tests/            # 评测集与测试
│   └── Dockerfile
└── frontend/             # Vue3 SPA（Vite + TypeScript + Element Plus）
    ├── src/views/        # 11 个页面组件
    ├── src/components/   # AI 助手挂件、公共导航
    ├── src/api/          # axios 请求封装（token 透传、统一拆壳）
    └── public/           # 样式与图片资源
```

## 快速启动

**前置**：装好 Docker Desktop；MySQL 在本机 3306 端口、库名 `hmdp`（可导入 `backend/src/main/resources/db/hmdp.sql`）。

```bash
# 1. 填入你自己的智谱 API Key（在仓库根目录建 .env 文件）
cp agent/.env.example .env
# 编辑 .env，把 ZHIPU_API_KEY 换成你自己的

# 2. 一键启动
docker compose up -d --build

# 3. 打开浏览器
# http://localhost:8080
```

停止：`docker compose down`

## 评测

```bash
cd agent
./.venv/Scripts/python.exe -m tests.eval --tag 我的测试
```

结果：`Recall@3 = 100%`，`MRR = 0.9510`（基线 0.9118，引入 rerank 后提升；本地纯计算，不需要外部 API）。

## 说明

- 密钥不会进仓库：只有 `.env.example` 模板，真实 `.env` 已忽略。
- 支付是演示用的模拟支付，不接真实支付网关。
- AI 助手只生成待支付订单，**不涉及资金**，付款必须用户在页面完成。

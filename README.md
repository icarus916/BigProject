# Little Blue Note（小蓝书）

Little Blue Note 是一个面向科研、法律、医学和知识创作者的学术社交平台。项目采用 Spring Cloud 微服务、Vue 3 单页应用、MySQL、Redis、RabbitMQ 和 Nacos，并通过多层超图推荐模型提供内容发现与搜索排序。

本版本已加入完整的双向好友与一对一实时聊天系统：只有好友申请被接受后才能创建会话和发送消息；好友关系、消息、未读数、举报、封禁和可靠投递事件均持久化到数据库。

## 快速开始

### 前置环境

- Windows 10/11（推荐）或 macOS。
- Docker Desktop / Docker Engine，并支持 Docker Compose v2。
- JDK 17+、Maven、Node.js 18+ 与 npm。

### Windows 最短启动路径

1. 复制环境变量模板：

   ```powershell
   Copy-Item .env.example .env
   ```

2. 编辑 `.env`，至少为 `LBN_JWT_SECRET` 填入一个不少于 32 个 UTF-8 字节的随机值。共享或生产环境还必须替换数据库和 RabbitMQ 的默认密码。
3. 在项目根目录启动完整系统：

   ```powershell
   powershell.exe -ExecutionPolicy Bypass -File .\scripts\start_all.ps1
   ```

启动脚本会按需安装前端和 layer-sync 的 npm 依赖、构建后端、启动基础设施与应用服务，并验证普通用户和管理员登录。首次启动需要拉取 Docker 镜像和 Maven/npm 依赖，因此耗时会更长。

启动完成后可访问：

| 地址 | 用途 |
|---|---|
| `http://127.0.0.1:5173` | Little Blue Note 前端 |
| `http://127.0.0.1:8080` | Gateway API |
| `http://127.0.0.1:8848/nacos` | Nacos 控制台 |
| `http://127.0.0.1:15672` | RabbitMQ 管理控制台（端口可由 `.env` 覆盖） |
| `http://127.0.0.1:9099/api/layer/status` | Layer Sync 状态接口 |

如只想确认各服务是否已监听，可运行：

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\scripts\status_all.ps1
```

## 一、主要功能

### 1. 用户与内容

- 用户注册、普通用户登录、管理员独立登录。
- 注册用户名仅允许 ASCII 字母、数字和下划线；新用户头像自动显示用户名前两个字符。
- 个人资料、头像、简介、教育背景和兴趣标签。
- 关注/取消关注（单向关系，与好友关系相互独立）。
- 发布帖子、点赞、收藏、评论、浏览量统计。
- Discover 个性化推荐、全文搜索和多层超图重排。
- 管理员用户列表、用户检索和平台统计。

### 2. 双向好友

- 根据用户 ID 或个人主页发送好友申请，可附带 200 字以内备注。
- 收到的申请、发出的申请、好友列表、黑名单分开管理。
- 接受、拒绝、撤销申请；重复请求采用幂等处理。
- 好友关系使用规范化用户对 `(较小用户 ID, 较大用户 ID)`，数据库唯一索引保证双方只能存在一条关系。
- 接受申请与创建私聊会话在同一个数据库事务中完成。
- 删除好友会关闭会话；拉黑会解除好友关系并禁止继续互动。
- 好友事件写入审计表，并通过实时通道通知对方。

好友状态流转：

```text
NONE / REJECTED / CANCELLED / DELETED
                 │ 发送申请
                 ▼
              PENDING
        ┌────────┼────────┐
        │接受    │拒绝    │撤销
        ▼        ▼        ▼
     ACCEPTED  REJECTED  CANCELLED
        │删除/拉黑
        ▼
      DELETED
```

### 3. 一对一实时聊天

- 只有状态为 `ACCEPTED` 的好友可以开启或继续会话。
- STOMP over WebSocket 实时接收消息、好友事件、已读回执和正在输入状态。
- HTTP 写入 + 数据库 Outbox + RabbitMQ + WebSocket 的可靠投递链路。
- 每条消息包含客户端幂等号，网络重试不会重复入库。
- 2000 字限制、空消息校验、每分钟发送限流、好友申请限流。
- 会话列表、最近消息、未读数、历史消息游标分页。
- 消息已读回执、两分钟内撤回、举报不当消息。
- 在线状态使用 Redis TTL 和心跳维护；Redis 故障不会阻断核心聊天。
- 前端自动重连；离线期间未收到的实时事件可从消息历史和未读数恢复。

实时消息链路：

```mermaid
sequenceDiagram
    participant A as 发送方浏览器
    participant G as Gateway
    participant C as Chat Service
    participant DB as MySQL
    participant MQ as RabbitMQ
    participant B as 接收方 WebSocket
    A->>G: POST /api/chat/.../messages
    G->>C: JWT 校验后的可信用户身份
    C->>DB: 同一事务写入 Message、Unread、Outbox
    C-->>A: 返回持久化消息
    C->>MQ: 定时发布 Outbox 事件
    MQ->>C: 每个聊天实例独立消费队列
    C->>B: /user/queue/messages
    B->>G: PUT read cursor
    G->>C: 更新已读位置
    C-->>A: /user/queue/read-events
```

### 4. 聊天治理与数据库管理

- 管理员首页使用 ECharts 展示用户、帖子、互动和聊天趋势，支持 `24h`、`7d`、`30d` 三种时间范围。
- 指标卡展示注册用户、当前在线、今日活跃事件和待处理事项，并分别从 User、Post、Chat 服务聚合数据。
- 在线人数以 WebSocket Redis TTL 心跳为准，断线后不再被登录令牌的 7 天有效期误计为在线。
- 管理后台统计活跃好友数、待处理申请、活跃会话、今日消息、开放举报、限制数和投递积压。
- 管理员查看并处理消息举报。
- 管理员可对用户添加 `CHAT_BAN` 或 `FRIEND_BAN`，支持截止时间和永久限制。
- 限制到期后定时自动失效。
- 管理后台查看数据库 Outbox 状态、失败原因和重试次数，并可手动重试失败事件。
- 已成功发布的 Outbox 默认保留 7 天后清理，避免业务表无限增长。
- Flyway 管理增量迁移；完整初始化脚本仍保留在 `backend/sql`。
- 外键、唯一索引、检查约束和事务保证关系、会话与消息的一致性。

## 二、技术架构

| 技术 | 作用 |
|---|---|
| Spring Boot / Spring MVC | 用户、帖子、推荐、聊天 REST 服务 |
| Spring Cloud Gateway | 统一入口、JWT 校验、HTTP/WebSocket 路由 |
| Nacos | 服务发现和可选配置中心 |
| OpenFeign | 微服务间用户资料批量查询 |
| MyBatis Plus | 关系、会话、消息及现有业务数据持久化 |
| Flyway | 聊天数据库增量迁移 |
| MySQL 8 | 主业务数据库 `little_blue_note` |
| Redis | 推荐缓存、限流、在线状态、实时事件去重 |
| RabbitMQ | 帖子事件、跨层事件、聊天 Outbox 事件 |
| STOMP / WebSocket | 用户专属实时消息队列 |
| Vue 3 / Pinia / Vue Router | 前端页面、好友状态和聊天状态管理 |
| `@stomp/stompjs` | 浏览器 STOMP 客户端、心跳和自动重连 |
| Node.js layer-sync | 委员会层实时同步与跨网络更新 |

默认服务端口：

| 端口 | 服务 |
|---:|---|
| 5173 | Vue 前端 |
| 8080 | Spring Cloud Gateway |
| 8081 | User Service |
| 8082 | Post Service |
| 8083 | Recommend Service |
| 8084 | Chat Service |
| 9099 | Node layer-sync |
| 8848 / 9848 | Nacos HTTP / gRPC |
| 3306 | MySQL（Docker 映射端口；容器内为 3306） |
| 6379 | Redis |
| 5672 / 15672 | RabbitMQ / 管理控制台 |

如果这些宿主机端口已被本机服务占用，可在 `.env` 中覆盖 `LBN_DB_PORT`、`LBN_REDIS_PORT`、`LBN_RABBIT_PORT` 和 `LBN_RABBIT_MANAGEMENT_PORT`；容器内部端口保持不变。例如可使用 MySQL `3307`、Redis `6380`、RabbitMQ `5673/15673`。

修改 `LBN_DB_PORT` 时，必须同时把 `LBN_DB_URL` 中的端口改成相同值；Java 服务通过 JDBC URL 连接数据库，不会根据 `LBN_DB_PORT` 自动重写连接串。Redis 和 RabbitMQ 服务会直接读取各自的 host/port 环境变量。

## 三、项目文件夹作用

```text
bluenote/
├─ .github/workflows/ci.yml           GitHub Actions 后端测试与前端构建
├─ backend/                         Java 后端 Maven 多模块工程
│  ├─ lbn-common/                  公共 Result、UserDTO、JWT、请求头和 MQ 常量
│  ├─ lbn-gateway/                 JWT 认证、可信身份头注入、HTTP/WS 路由
│  ├─ lbn-user-service/            登录注册、资料、关注、用户和管理员接口
│  ├─ lbn-post-service/            帖子、评论、点赞、收藏和帖子事件
│  ├─ lbn-recommend-service/       推荐、搜索、Redis 缓存和超图模型读取
│  ├─ lbn-chat-service/            好友、会话、消息、WebSocket、Outbox、治理
│  └─ sql/                         全量 schema.sql 与演示 seed.sql
├─ frontend/                       Vue 3 + Vite 前端
│  ├─ src/api/                     Axios 实例、JWT 请求拦截和 401 处理
│  ├─ src/components/              帖子等复用组件
│  ├─ src/realtime/                STOMP WebSocket 连接、订阅、重连、输入事件
│  ├─ src/router/                  页面路由和用户/管理员权限守卫
│  ├─ src/store/                   auth、friend、chat 三类 Pinia 状态
│  ├─ src/styles/                  全局主题和基础组件样式
│  └─ src/views/                   登录、发现、搜索、好友、消息、资料和后台页面
├─ layer-sync-service/             Node.js 委员会层同步服务
├─ data/
│  ├─ raw/                         原始 Senate bills / committees 数据
│  └─ generated/                   用户、帖子、推荐模型和委员会事件数据
├─ infra/
│  ├─ docker-compose.yml           MySQL、Redis、RabbitMQ、Nacos 可复现编排
│  └─ nacos/                       本地 Nacos 发行文件（无 Docker 时可用）
├─ scripts/
│  ├─ setup_env.sh                 macOS 首次环境安装
│  ├─ start_all.sh / stop_all.sh   macOS 启停脚本
│  ├─ start_all.ps1 / stop_all.ps1 Windows 一键启停脚本
│  ├─ status_all.ps1               Windows 服务状态检查
│  ├─ load_env.ps1                 从 .env 加载当前终端所需的环境变量
│  ├─ run_java_service.ps1         Windows 单个 Java 服务启动封装
│  ├─ push_to_github.ps1/.sh       安全创建或连接远程仓库并推送
│  ├─ realtime_chat_smoke.mjs      双用户 HTTP + STOMP 端到端实时冒烟测试
│  ├─ offline_chat_acceptance.mjs   无 WebSocket 的离线好友与消息验收
│  ├─ chat_acceptance.mjs          好友、聊天、治理和权限完整验收脚本
│  ├─ presence_smoke.mjs           WebSocket 在线人数统计验收
│  ├─ recommend_acceptance.mjs     推荐、点赞和收藏端到端验收
│  ├─ evaluate_recommend.py        推荐模型离线指标评估
│  ├─ prepare_data.py              数据准备与推荐信号预计算
│  ├─ gen_sql.py                   生成演示数据 SQL
│  └─ fetch_avatars.py             头像补全
├─ .env.example                    基础设施和服务环境变量模板
├─ .gitattributes                  跨平台换行与二进制文件规则
├─ .gitignore                      排除依赖、构建产物、日志和本地密钥
└─ README.md                       本文档
```

### `lbn-chat-service` 内部结构

| 目录 | 作用 |
|---|---|
| `config` | MyBatis、Redis、RabbitMQ、WebSocket 和心跳配置 |
| `controller` | 好友、聊天和管理员 REST 接口 |
| `dto` | 参数校验后的请求对象 |
| `entity` | 好友、会话、消息、举报、限制和 Outbox 实体 |
| `exception` | 统一业务异常及 HTTP 错误返回 |
| `mapper` | MyBatis Plus Mapper、行锁和原子更新 SQL |
| `mq` | Outbox 发布和 RabbitMQ 实时事件消费 |
| `service` | 好友状态机、聊天规则、治理、限流、维护任务 |
| `util` | 好友规范化用户对和消息输入策略 |
| `websocket` | 用户 Principal、在线状态、输入状态控制器 |
| `resources/db/migration` | Flyway V2 好友聊天表、V3 用户 ID 并发加固 |
| `src/test` | 好友边界、消息校验和实时投递去重测试 |

## 四、聊天数据库表

| 表名 | 作用与关键约束 |
|---|---|
| `lbn_friend_relation` | 双向好友关系；规范化用户对唯一；带状态和乐观锁版本 |
| `lbn_friend_event` | 申请、接受、拒绝、删除、拉黑审计日志 |
| `lbn_user_block` | 单向黑名单；拉黑人与被拉黑人唯一 |
| `lbn_conversation` | 一段好友关系对应唯一私聊会话 |
| `lbn_conversation_member` | 两名成员、未读数、已读游标、置顶/静音状态 |
| `lbn_message` | 文本消息、客户端幂等号、回复目标、撤回状态 |
| `lbn_chat_outbox` | 业务事务内可靠事件，记录发布状态、重试和错误 |
| `lbn_user_chat_restriction` | 管理员聊天/好友功能限制及有效期 |
| `lbn_chat_report` | 用户消息举报、处理人、结果和处理时间 |

不要在已经存在数据的环境中重新执行 `schema.sql`，因为它是全量重建脚本。已有数据库应由 Chat Service 启动时运行 Flyway 增量迁移。

## 五、关键接口

### 好友接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/friends/requests` | 发送好友申请 |
| GET | `/api/friends/requests/incoming` | 收到的申请 |
| GET | `/api/friends/requests/outgoing` | 发出的申请 |
| POST | `/api/friends/requests/{id}/accept` | 接受并创建会话 |
| POST | `/api/friends/requests/{id}/reject` | 拒绝申请 |
| POST | `/api/friends/requests/{id}/cancel` | 撤销申请 |
| GET | `/api/friends` | 好友列表 |
| GET | `/api/friends/{userId}/status` | 与指定用户的关系状态 |
| DELETE | `/api/friends/{userId}` | 删除好友并关闭会话 |
| POST/DELETE | `/api/friends/{userId}/block` | 拉黑/解除拉黑 |

### 聊天接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/chat/conversations/private/{friendId}` | 开启或获取好友会话 |
| GET | `/api/chat/conversations` | 会话列表和未读数 |
| GET | `/api/chat/conversations/{id}/messages` | `beforeId` 游标历史消息 |
| POST | `/api/chat/conversations/{id}/messages` | 发送幂等消息 |
| PUT | `/api/chat/conversations/{id}/read` | 更新已读游标 |
| POST | `/api/chat/messages/{id}/recall` | 两分钟内撤回 |
| POST | `/api/chat/messages/{id}/report` | 举报消息 |
| GET | `/api/chat/presence?ids=1,2` | 批量查询在线状态 |

WebSocket 端点为 `/ws/chat`。客户端在 STOMP `CONNECT` 帧传入 `Authorization: Bearer <JWT>`，仅允许订阅自己的 `/user/queue/*`，仅允许向 `/app/chat/typing` 发送输入状态。

## 六、环境配置

复制 `.env.example` 并在共享或生产环境替换所有默认密码与 JWT 密钥。主要变量如下：

| 变量 | 说明 |
|---|---|
| `LBN_DB_URL`、`LBN_DB_USER`、`LBN_DB_PASSWORD` | Java 服务的 MySQL JDBC 连接串和凭据 |
| `LBN_DB_PORT` | Docker 暴露的 MySQL 宿主端口；修改后也要同步修改 `LBN_DB_URL` |
| `LBN_REDIS_HOST`、`LBN_REDIS_PORT` | Redis 地址和宿主端口 |
| `LBN_RABBIT_HOST`、`LBN_RABBIT_PORT` | RabbitMQ AMQP 地址和宿主端口 |
| `LBN_RABBIT_MANAGEMENT_PORT` | RabbitMQ 管理控制台宿主端口 |
| `LBN_RABBIT_USER`、`LBN_RABBIT_PASSWORD` | RabbitMQ 凭据 |
| `LBN_NACOS_ADDR` | Nacos 服务发现地址 |
| `LBN_JWT_SECRET` | 必填，至少 32 个 UTF-8 字节；所有签发和校验 JWT 的服务必须完全一致 |
| `LBN_WS_ALLOWED_ORIGINS` | 逗号分隔的 WebSocket Origin pattern |

`.env` 包含本地密钥且已被 `.gitignore` 排除，不要提交到版本库。

## 七、启动方式

### Windows 一键启动（推荐）

确保 Docker Desktop、JDK 17+、Maven、Node.js 已安装，并已准备 `.env`。在项目根目录执行：

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\scripts\start_all.ps1
```

该脚本会自动启动 Docker Desktop（如尚未运行）、MySQL、Redis、RabbitMQ、Nacos、五个 Java 服务、layer-sync 和 Vue 前端，并在最后验证普通用户和管理员登录接口。重复执行会识别本项目已经管理的进程；如果端口属于其他项目或未受管理的进程，会给出明确冲突信息而不会误判为启动成功。

可选参数：

| 参数 | 作用 |
|---|---|
| `-SkipBuild` | 使用已有 JAR，跳过 Maven 构建 |
| `-SkipFrontend` | 不启动 Vue 前端 |
| `-SkipLayerSync` | 不启动 Node.js layer-sync 服务 |
| `-StartupTimeoutSeconds <30-300>` | 调整等待 Docker Desktop 启动的超时时间，默认 180 秒 |

检查全部服务状态：

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\scripts\status_all.ps1
```

停止应用进程但保留数据库等基础设施：

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\scripts\stop_all.ps1
```

同时停止 Docker 基础设施（保留数据卷）：

```powershell
powershell.exe -ExecutionPolicy Bypass -File .\scripts\stop_all.ps1 -StopInfrastructure
```

### 方式 A：Docker 启动基础设施

需要 Docker Desktop / Docker Engine 与 JDK 17+、Maven、Node.js。

```powershell
Copy-Item .env.example .env
docker compose --env-file .env -f infra/docker-compose.yml up -d
```

将 `.env` 中相同的变量加载到启动 Java 服务的终端，然后构建：

```powershell
cd backend
mvn clean package
cd ../frontend
npm install
npm run dev
```

后端服务可分别执行各模块 `target/*.jar`。先确认 Nacos、MySQL、Redis、RabbitMQ 健康，再启动 8081–8084 服务和 8080 网关。

Docker 的 MySQL 初始化脚本只会在数据卷第一次创建时执行。需要保留数据时不要删除 `lbn_mysql_data` 卷。

### 方式 B：已有本地基础设施

本地 MySQL、Redis、RabbitMQ 和 Nacos 使用默认端口时，可设置相应账号密码后直接构建启动。macOS 也可继续使用：

```bash
bash scripts/setup_env.sh
bash scripts/start_all.sh
```

演示账号：

| 角色 | 用户名 | 密码 |
|---|---|---|
| 普通用户 A | `mcclellan` | `lbn123456` |
| 普通用户 B | `ervin` | `lbn123456` |
| 管理员 | `admin` | `admin123` |

种子数据中的明文演示密码会在首次成功登录后自动迁移为 BCrypt；新注册账号始终使用 BCrypt 保存。

## 八、测试与验收

### 后端自动化测试

```powershell
cd backend
mvn test
```

测试覆盖：

- 管理员趋势范围 `24h`、`7d`、`30d` 的时间桶生成、SQL 格式和非法参数回退。
- 好友用户对双向规范化、自好友与非法成员拒绝。
- 消息客户端幂等号、空文本、长度和 Unicode 边界。
- RabbitMQ 事件投递到指定用户私有队列。
- 相同 Outbox 事件重复投递抑制。
- 在随机真实端口上完成 JWT STOMP CONNECT、私有队列订阅与消息帧往返。
- 推荐模型权重、邻居引用和信号数值完整性。
- 推荐排序、自内容降权和委员会跨层动态增益。

### 推荐算法离线评估

无需启动服务即可执行：

```powershell
python scripts/evaluate_recommend.py
```

脚本会输出模型用户覆盖率、信号有效率、Top-K 帖子与作者覆盖率、领域多样性、用户间个性化差异和自推荐率。由于当前数据集没有历史曝光/点击标签，脚本不会伪造 Precision、Recall 或 NDCG；获得真实日志后，可按 `曝光 → 点击/点赞/收藏` 构造时间切分再补充这些准确率指标。

### 推荐与点赞收藏端到端验收

启动完整系统后执行：

```powershell
node scripts/recommend_acceptance.mjs
```

脚本会验证两个账号获得不同的有序推荐、推荐解释和权重正常，并临时切换一个帖子的点赞状态，检查批量状态、Profile 活动列表和帖子计数一致，最后恢复原始数据。

已有 MySQL 数据卷若需要补充演示点赞/收藏关系并重算计数，可执行 `backend/sql/seed_interactions.sql`。脚本使用 `INSERT IGNORE`，可安全重复运行。

### 管理员在线人数验收

启动完整系统后执行：

```powershell
node scripts/presence_smoke.mjs
```

脚本会使用普通用户建立并关闭一次 WebSocket 连接，同时以管理员账号读取统计接口，验证在线人数严格按 `连接前 → 连接后 +1 → 断开后恢复` 变化。

### 前端生产构建

```powershell
cd frontend
npm run build
```

### 双用户实时端到端冒烟测试

先启动所有基础设施、后端服务与网关，然后执行：

```powershell
node scripts/realtime_chat_smoke.mjs
```

脚本会自动完成：两个用户登录 → 建立或复用好友关系 → 两端建立 STOMP 连接 → A 持久化发送消息 → B 实时收到相同消息 → B 更新已读 → A 实时收到已读回执。成功输出类似：

```text
PASS conversation=1 message=1 sender=1 recipient=2
```

可用 `LBN_SMOKE_HTTP`、`LBN_SMOKE_WS`、`LBN_SMOKE_USER_A/B`、`LBN_SMOKE_PASSWORD_A/B` 覆盖测试地址和账号。

### 完整好友与聊天验收

```powershell
node scripts/chat_acceptance.mjs
```

该脚本使用三个普通账号和一个管理员账号，验证无好友禁止聊天、重新加好友、实时送达、未读数、幂等、防越权、已读回执、撤回、举报处理、聊天禁言、解除限制以及数据库 Outbox 管理。测试成功会输出 `PASS checks=33 ...`。

## 九、安全与一致性要点

- 网关先删除客户端传入的 `X-User-Id` / `X-User-Role`，再写入 JWT 解析结果，防止身份头伪造。
- WebSocket 握手不信任查询参数；身份在 STOMP CONNECT 帧中再次校验。
- 用户不能订阅他人的队列，也不能通过 WebSocket 绕过 REST 业务校验发送消息。
- 好友接受、会话创建、消息写入、未读更新和 Outbox 写入使用数据库事务。
- 关系唯一索引、消息幂等唯一索引和行锁处理重复提交与并发操作。
- 消息内容在 Vue 中按文本渲染，避免直接注入 HTML。
- Redis 限流采用故障开放策略，缓存故障不会造成核心数据丢失；数据库规则仍然有效。
- RabbitMQ 投递采用 Publisher Confirm、死信队列、指数退避和数据库重试记录。
- 每个 Chat Service 实例声明独立自动删除队列，使水平扩容时每个本地 STOMP Broker 都能获得事件；Redis 去重键包含实例 ID。

### 好友与消息离线验收

好友申请和消息以数据库状态为准，WebSocket 只负责在线时的即时提醒。发送申请或消息时不检查发送方、接收方的在线状态；离线用户下次登录、WebSocket 重连、浏览器回到前台或定时同步时会从 HTTP 接口恢复好友申请、会话、历史消息和未读数。

完整系统启动后，可执行以下测试验证双方都不建立 WebSocket 时仍能完成好友申请和消息投递：

```powershell
node scripts/offline_chat_acceptance.mjs
```

脚本使用两个独立演示账号，验证离线申请、离线接受、离线发消息、未读恢复、历史恢复和已读更新，并在结束时清理测试好友关系。成功输出包含 `PASS checks=20 ... websockets=0`。

### 旧 MySQL 数据卷的帖子发布修复

`lbn_post.id` 必须是 `AUTO_INCREMENT`，以便发布接口能够获取数据库生成的帖子 ID。Windows 启动脚本会在启动 Docker 基础设施后自动检查该列；发现旧数据卷缺少自增属性时，会安全地执行 `backend/sql/migrate_post_auto_increment.sql` 所对应的修复，不会清空已有帖子或数据卷。

## 十、常见问题

### 启动时报 `LBN_JWT_SECRET` 错误

确认项目根目录存在 `.env`，并且 `LBN_JWT_SECRET` 的值至少包含 32 个 UTF-8 字节。不要继续使用公开示例或团队成员共享过的密钥。

### 端口已被占用

`start_all.ps1` 会区分本项目管理的进程和外部进程。先运行 `scripts/status_all.ps1` 检查状态；如需修改基础设施端口，请更新 `.env`。修改 MySQL 端口时不要忘记同步更新 `LBN_DB_URL`。

### 服务未能启动或页面无法访问

应用标准输出和错误日志位于 `logs/`，受管进程元数据位于 `run/`。优先查看对应服务的 `*.err.log`，再确认 Docker Desktop 正常运行以及 MySQL、Redis、RabbitMQ、Nacos 均已就绪。

### 首次启动时间过长

首次运行需要拉取 Docker 镜像、下载 Maven 依赖并安装两个 Node.js 工程的依赖。Docker Desktop 启动较慢时，可通过 `-StartupTimeoutSeconds` 将等待时间提高到最多 300 秒。

## License

Academic / demonstration project. Senate 数据来自公开的国会超图数据集。

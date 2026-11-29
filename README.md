# PeakFlow · 秒杀商城

一个以前后端分离为基础的秒杀商城项目，覆盖 **秒杀抢购、支付资金、退款售后** 三条完整业务闭环。

秒杀链路采用「购买权门闩 → Redis Lua 原子预扣 → RocketMQ 异步落库 → DB 唯一索引兜底」四层防线；支付与退款链路强调验签、金额比对、CAS 幂等和状态机收敛。

<p align="left">
  <img alt="Java" src="https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-2.7.18-6DB33F?logo=springboot&logoColor=white">
  <img alt="Vue" src="https://img.shields.io/badge/Vue-3.4-42B883?logo=vuedotjs&logoColor=white">
  <img alt="MySQL" src="https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white">
  <img alt="Redis" src="https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white">
  <img alt="RocketMQ" src="https://img.shields.io/badge/RocketMQ-4.9.7-2C3E50">
  <img alt="Docker Compose" src="https://img.shields.io/badge/Docker%20Compose-ready-2496ED?logo=docker&logoColor=white">
</p>

## 界面预览

| 商城首页 | 限时秒杀 |
|---|---|
| ![商城首页](docs/screenshots/mall-home.png) | ![限时秒杀](docs/screenshots/seckill.png) |
| **管理后台** | **登录页** |
| ![管理后台](docs/screenshots/admin-dashboard.png) | ![登录页](docs/screenshots/login.png) |

> 截图来自 `docker compose up -d --build` 启动后的实际运行页面。

## 功能模块

### 商城端

| 模块 | 说明 |
|---|---|
| 首页 / 商品 | 分页、分类筛选、商品详情 |
| 秒杀专区 | 只展示有效秒杀商品；抢购后返回 `requestId`，前端轮询结果 |
| 购物车 | Redis Hash 存储，勾选态前端维护 |
| 结算下单 | 地址选择、多商品、待付款订单配额校验 |
| 订单中心 | 列表/详情、取消、支付、确认收货、申请售后 |
| 地址 / 个人中心 | 地址 CRUD、默认地址、改昵称、改密码、头像、登录日志 |

### 管理后台

| 模块 | 权限点 |
|---|---|
| 数据看板 | `stats:view` |
| 用户 / 商品 / 分类 / 秒杀管理 | `user:manage` / `product:manage` / `category:manage` / `seckill:manage` |
| 订单管理 | `order:read` / `order:ship` |
| 退款工作台 | `refund:read` / `refund:audit` / `refund:close` |

### MockPay

内置一个模拟第三方支付平台，让支付与退款闭环可以完全本地跑通：

- `GET /mock-pay/cashier`：收银台页面
- `POST /mock-pay/pay`：收款并回调 `/pay/notify`
- `POST /mock-pay/refund`：退款并回调 `/refund/notify`

可通过 `mock-pay.fail-rate`、`mock-pay.refund-fail-rate` 注入失败，验证回调失败、退款失败重试等异常分支。

## 技术栈

| 层 | 选型 |
|---|---|
| 后端 | Java 17、Spring Boot 2.7.18、Spring MVC、Spring Security、JWT |
| 持久层 | MyBatis-Plus 3.5.3.1、MySQL 8.0、HikariCP |
| 缓存 / 分布式锁 | Redis 7（Lettuce）、Redisson |
| 消息队列 | RocketMQ 4.9.7（秒杀异步落库、订单超时延迟消息） |
| 接口文档 | springdoc-openapi 1.8.0 |
| 可观测性 | Actuator + Micrometer/Prometheus、TraceId 日志 |
| 前端 | Vue 3.4、Vite 5、Element Plus、Pinia、Vue Router、axios |
| 测试 | JUnit 5 + Mockito、Vitest + Vue Test Utils、Postman/Newman |
| 部署 | Docker Compose、Nginx |

## 系统架构

```mermaid
flowchart LR
    U["浏览器 / Postman"] --> N["nginx :80<br/>唯一对外入口"]
    N -->|静态资源| FE["Vue 3 前端"]
    N -->|"/api 反向代理"| B1["backend1 :8080"]
    N -->|"/api 反向代理"| B2["backend2 :8080"]
    B1 --> M[("MySQL 8.0")]
    B1 --> R[("Redis 7")]
    B1 --> Q[("RocketMQ 4.9.7")]
    B2 --> M
    B2 --> R
    B2 --> Q
    Q -->|seckill_topic| C["SeckillConsumer"]
    C --> M
```

- 前端开发态由 Vite 将 `/api` 代理到 `localhost:8080`，生产态由 Nginx 统一反代。
- 两个后端实例使用同一镜像，通过 `SNOWFLAKE_WORKER_ID` 区分雪花 ID 机器位；定时任务用 Redisson 锁避免重复执行。
- 中间件与后端默认不向宿主机发布端口，只通过 Compose 网络访问。

## 快速开始

```bash
git clone https://github.com/we1-230/PeakFlow.git && cd PeakFlow
cp .env.example .env        # 至少填写 JWT_SECRET（≥32 字节随机串）
docker compose up -d --build
```

打开 **http://localhost**（唯一入口）。

| 入口 | 地址 | 演示账号 |
|---|---|---|
| 商城端 | http://localhost/ | `malluser / User123456` |
| 管理后台 | http://localhost/admin/login | `pfadmin / Admin123456` |

> 演示账号来自 `deploy/mysql/init/04-demo-account.sql`，仅用于本地演示，生产环境不要加载该脚本。

## 本地开发

```bash
# 后端
cd backend
./mvnw clean package -DskipTests
java -jar target/PeakFlow-1.0-SNAPSHOT.jar --spring.profiles.active=dev

# 前端
cd frontend
npm ci
npm run dev          # http://localhost:3000
```

本机直跑时，MySQL / Redis / RocketMQ 地址由环境变量注入；`.env` 是宿主机视角，容器内会被 Compose 覆盖为服务名。

## 关键设计

### 秒杀链路

```text
① Redis SETNX 购买权门闩     同一用户同一商品只放行一次
② Redis Lua 原子预扣库存     库存不足直接失败，避免超卖
③ RocketMQ 异步落库          接口返回 requestId，消费者事务建单
④ DB 唯一索引兜底            uk_seckill_user_product，一人一单最终防线
```

- 预扣 Key 缺失（Lua 返回 `-2`）时从 DB 重建后重试一次，避免缓存丢失导致无法下单。
- MQ 发送失败时降级同步落库，且**不回滚 Redis 预扣**：DB 也会扣一次，回滚反而会造成 Redis/DB 库存漂移。
- 消费者先做消息幂等门闩，再在事务内做 DB 权威校验、条件扣库存、写订单与明细；业务失败回滚 Redis 预扣，基础设施异常交给 MQ 重试。
- 应用层当前**未内置接口限流**；接口容量测试在无限流条件下进行，生产建议在网关或入口层补充限流。

### 库存口径

`stock` 与 `seckillStock` 是两个独立字段：

| 字段 | 普通商品 | 秒杀商品 |
|---|---|---|
| `stock` | 真实可售量 | 恒为 0 |
| `seckillStock` | 无意义 | 真实可抢量 |

所有展示库存、判断售罄的地方都先看 `isSeckill` 再决定读哪个字段。

### 订单与退款状态机

- 订单：`0 待付款 → 1 已付款 → 2 已发货 → 3 已完成`，分支 `4 已取消`、`5 已关闭`、`6 已退款`。
- 退款：`0 待审核 / 1 退款中 / 2 退款成功 / 3 退款失败 / 4 已驳回 / 5 用户已撤销 / 6 已作废 / 7 待用户退货`。
- 状态流转使用条件更新（CAS），避免并发覆盖；退款中间态由定时任务和配置化超时规则收敛。
- 支付回调做验签、时间戳防重放、金额比对和 CAS 幂等，避免改价与重复入账。

## 测试

| 类型 | 规模 | 命令 |
|---|---|---|
| 后端单元测试 | 59 个用例 / 6 个测试类 | `cd backend && ./mvnw test` |
| 后端集成测试 | 22 个用例 / 3 个测试类 | `cd backend && ./mvnw verify` |
| 接口回归 | 9 个请求 / 30 条断言 | `cd backend/postman && newman run PlekFlow-API.postman_collection.json -e env-dev.postman_environment.json` |
| 前端测试 | Vitest 单元 / 集成 / 回归 | `cd frontend && npm test` |

> 集成测试需要 MySQL、Redis、RocketMQ 可达；只跑单元测试不需要中间件。

## 性能压测

压测对象为 `POST /seckill/order`，最简 JMX：CSV 提供 Token/地址/商品，无定时器、无断言、不轮询结果；压完以 DB 订单/明细、Redis 门闩/结果、MQ 积压五方对账。应用层当前未内置限流，压测在无限流条件下进行，测的是接口本身容量。

### 下单

| 档位 | 并发 × 循环 | 请求数 | 受理 TPS | 平均 RT | P99 | 落库订单 |
|---|---|---:|---:|---:|---:|---:|
| L1 | 100 × 10 | 1,000 | 144.99/s | 618ms | 738ms | 1,000 |
| L2 | 300 × 10 | 3,000 | **176.19/s** | 1,618ms | 2,288ms | 3,000 |
| L3 | 500 × 6 | 3,000 | 168.45/s | 2,157ms | 3,049ms | 3,000 |

- 300 并发为吞吐拐点；500 并发吞吐反降 4.4%，P99 再升 33%。
- 三档均 0 HTTP 错误、0 重复用户+商品、MQ `Diff Total=0`。
- L3 压测中 jstack 显示 **178/200 个 Tomcat 线程** 阻塞在 `RocketMQTemplate.syncSend` 等 Broker ACK；Broker `sendMessageThreadPoolNums=4`，瓶颈定位到 MQ 同步应答，而不是 DB。

### 防超卖

300 并发抢 50 库存：**50 单成功、250 个请求返回业务码 3005（库存不足，HTTP 仍为 200）**；DB/Redis 库存归零，无负数、无第 51 单。

### 分页

| 档位 | 并发 | 吞吐 | P99 |
|---|---:|---:|---:|
| P1 | 100 | 12,627.92 req/s | 9ms |
| P2 | 300 | **15,331.75 req/s** | 30ms |
| P3 | 500 | 15,216.29 req/s | 54ms |

300 并发为分页吞吐拐点；500 并发吞吐不再增长，P99 翻倍。

> 压测环境为单机，JMeter 与应用同机，绝对数字偏保守；以上是容量拐点，不是生产 SLA，也未做 10~30 分钟长稳。

## 目录结构

```text
PeakFlow/
├── backend/                 Spring Boot 后端
│   ├── src/main/java/       14 个控制器 / 69 个接口端点
│   ├── src/main/resources/  application-*.yml、mapper XML、2 个 Lua 脚本
│   ├── src/test/            59 个单元测试 + 22 个集成测试
│   ├── postman/             9 请求 / 30 断言回归集合
│   └── README.md            后端说明
├── frontend/                Vue 3 前端（商城端 + 管理后台）
├── deploy/                  MySQL 初始化、Nginx 配置与说明
├── docs/screenshots/        README 配图
├── docker-compose.yml       中间件 + 双后端 + Nginx
├── docker-compose.prod.yml  生产覆盖
└── .env.example             环境变量模板
```

## 文档

| 文档 | 内容 |
|---|---|
| [`backend/README.md`](backend/README.md) | 后端结构、运行、测试与秒杀链路说明 |
| [`deploy/mysql/README.md`](deploy/mysql/README.md) | 数据库初始化、演示/生产账号与授权 |
| [`deploy/nginx/README.md`](deploy/nginx/README.md) | Nginx 入口、反向代理与 HTTPS |

接口文档以运行时 Swagger 为准：`http://localhost/api/doc.html`（dev 开启，prod 关闭）。

## 已知边界

- 应用层未内置接口限流，生产需在网关或入口层补充。
- 性能数据来自单机、JMeter 同机环境，未做长时间稳定性测试，不能直接作为生产容量承诺。
- `04-demo-account.sql` 含公开演示密码，仅用于本地演示。
- 本机直跑与容器混用时，上传目录需要通过 OSS 或共享卷统一。

## License

本项目仅用于学习与技术演示。演示账号与 MockPay 密钥均为示例值，不具备真实安全性，请勿用于生产环境。

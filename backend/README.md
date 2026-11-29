# PeakFlow Backend

PeakFlow 秒杀商城的后端服务：Spring Boot 2.7 + MySQL + Redis + RocketMQ，覆盖秒杀、订单、支付、退款、商品、购物车、地址、用户与 RBAC 管理端。

## 技术栈

| 层 | 选型 |
|---|---|
| 语言 / 框架 | Java 17、Spring Boot 2.7.18、Spring MVC、Spring Security |
| 持久层 | MyBatis-Plus 3.5.3.1、MySQL 8.0、HikariCP |
| 缓存 / 锁 | Redis 7（Lettuce）、Redisson |
| 消息 | RocketMQ 4.9.7 |
| 鉴权 | JWT（jjwt）、BCrypt、`@PreAuthorize` |
| 文档 | springdoc-openapi 1.8.0 |
| 测试 | JUnit 5、Mockito、SpringBootTest + MockMvc、Postman/Newman |

## 代码结构

```text
src/main/java/com/zhou/peakflow/
├── controller/   14 个控制器，69 个接口端点
├── service/      业务接口
│   └── impl/     业务实现 + 各域 TxService 事务边界
├── consumer/     4 个 RocketMQ 消费者（秒杀、秒杀死信、订单超时、超时死信）
├── task/         3 个定时兜底任务
├── mapper/       11 个 MyBatis-Plus Mapper
├── pojo/ dto/ vo/ 实体、入参、出参
├── config/       21 个配置类（Security、Redis、线程池、TraceId 等）
├── security/     JWT 过滤器与用户上下文
├── guard/        商品操作前置校验
├── mockpay/      模拟第三方支付
└── exception/    业务异常与全局异常处理
```

资源目录：

- `application.yml` + `application-{dev,test,prod}.yml`
- `mapper/*.xml`
- `lua/seckill_decr.lua`：Redis 原子预扣
- `lua/seckill_stock_restore.lua`：库存回补

## 秒杀链路

```text
入口 doSeckill
  → Redis SETNX 购买权门闩（一人一单）
  → 商品详情 / 活动窗口校验
  → Redis Lua 原子预扣库存
  → 写“排队中”结果
  → RocketMQ syncSend
  → 返回 requestId（不等待 DB 落库）

消费者 SeckillConsumer
  → Redis SETNX 消息幂等门闩
  → 事务：DB 权威校验 + 条件扣库存 + 写订单/明细
  → 写成功/失败结果 + 发送订单超时延迟消息
```

关键点：

- 预扣 Key 缺失（Lua 返回 `-2`）时从 DB 重建后重试一次。
- MQ 发送失败降级同步落库，且不回滚 Redis 预扣，保证 Redis/DB 各扣一次。
- 一人一单最终由 DB 唯一索引 `uk_seckill_user_product` 兜底，不依赖 Redis。
- 应用层当前未内置接口限流；容量压测在无限流条件下进行，生产建议在网关或入口层补充。

## 构建与运行

```bash
# 构建
./mvnw clean package -DskipTests

# 运行（dev）
java -jar target/PeakFlow-1.0-SNAPSHOT.jar --spring.profiles.active=dev
```

必要环境变量：`DB_HOST`、`DB_PORT`、`DB_NAME`、`DB_USERNAME`、`DB_PASSWORD`、`REDIS_HOST`、`REDIS_PORT`、`ROCKETMQ_NAMESRV_ADDR`、`JWT_SECRET`、`MOCK_PAY_SECRET`。完整清单见根目录 `.env.example`。

## 测试

```bash
# 单元测试：59 个用例 / 6 个测试类，不需要中间件
./mvnw test

# 集成测试：追加 22 个用例 / 3 个测试类，需要 MySQL/Redis/RocketMQ
./mvnw verify

# 接口回归：9 个请求 / 30 条断言
cd postman
newman run PlekFlow-API.postman_collection.json -e env-dev.postman_environment.json
```

## 压测结论（摘要）

- 下单接口 `POST /seckill/order`：100/300/500 三档，300 并发受理峰值 **176.19 单/秒**、P99 **2.29s**；500 并发吞吐反降 4.4%、P99 升至 3.05s。
- 三档 1,000/3,000/3,000 单全部落库，0 重复，MQ `Diff Total=0`。
- jstack 显示 178/200 个 Tomcat 线程阻塞在 `RocketMQTemplate.syncSend`，Broker 发送线程仅 4 个，瓶颈在 MQ 同步应答，不是 DB。
- 防超卖：300 抢 50，50 单成功、250 个请求返回业务码 3005（HTTP 200），库存归零无负数。
- 分页：300 并发 **15,331.75 req/s**、P99 30ms；500 并发吞吐不再增长、P99 54ms。

> 压测为单机、JMeter 同机环境，数据只代表该环境下的容量拐点，不是生产 SLA，也未做长时间稳定性测试。

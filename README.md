# pay-info

SaaS 多租户支付账单对账中间件。

本项目专注于 T+1 支付账单链路：

- 微信支付、支付宝、汇付（AdaPay）官方 SDK 账单下载适配器。
- 流式 zip/gzip/原始定界符账单解析，带有限批量持久化。
- MySQL 主存储，可选 PostgreSQL 镜像双写。
- RocketMQ 5 Pop 消费模型，QoS/Prefetch = 1，CAS 状态转移。

## 技术栈

| 组件 | 版本/说明 |
|------|-----------|
| Java | 17 |
| Spring Boot | 3.5.14 |
| MySQL | 8.0+（主存储） |
| PostgreSQL | 16（可选镜像） |
| RocketMQ | 5.x（Pop 消费） |
| 支付宝 SDK | 4.40.852 |
| 微信支付 SDK | 0.2.17（支持 APIv3 和 APIv2） |
| 汇付 AdaPay SDK | 1.2.10 |

## 架构概览

```
┌──────────────────────────────────────────────────────┐
│                  定时调度 (T+1 Noon)                   │
│  PaymentBillT1PullScheduler                          │
│  └── 集群租约 → 按租户/渠道拉取昨日账单                  │
└──────────────────────┬───────────────────────────────┘
                       ▼
┌──────────────────────────────────────────────────────┐
│              应用层 Service 编排                        │
│  PaymentBillT1PullService                            │
│  └── 选择适配器 → 拉取账单 → 流式摄入                   │
└──────────────────────┬───────────────────────────────┘
                       ▼
┌─────────────────┐  ┌──────────────────┐  ┌──────────┐
│  支付宝适配器    │  │  微信支付适配器   │  │ AdaPay   │
│  AlipayAdapter  │  │  WechatPayAdapter │  │ Adapter  │
│  (官方 SDK)     │  │  (APIv3/v2)      │  │ (官方SDK) │
└─────────────────┘  └──────────────────┘  └──────────┘
                       ▼
┌──────────────────────────────────────────────────────┐
│              流式解析与摄入                              │
│  PaymentBillStreamingIngestionService                │
│  └── 解析 → 批量幂等写入 → 发布 MQ 消息                 │
└──────────────────────┬───────────────────────────────┘
                       ▼
┌──────────────────────────────────────────────────────┐
│              持久化层                                    │
│  MySQL 主库 (INSERT IGNORE 幂等)                       │
│  PostgreSQL 镜像 (双写，严格跟随)                       │
└──────────────────────┬───────────────────────────────┘
                       ▼
┌──────────────────────────────────────────────────────┐
│              RocketMQ 5 Pop 消费者                     │
│  CAS 读-检查-写 → 终态转移 (INIT→PROCESSED/IGNORED)    │
│  乐观锁冲突 → 延迟重试发布                               │
└──────────────────────────────────────────────────────┘
```

### 领域模型

- **PaymentBill**：中性支付账单聚合根，屏蔽平台差异。状态机为 `INIT → PROCESSED/IGNORED` 单向转移，通过乐观锁 (CAS) 保证并发安全。
- **PaymentChannel**：支付渠道枚举 — `WECHAT_PAY`（微信支付）、`ALIPAY`（支付宝）、`HUIFU`（汇付）。
- **TenantId** / **SourceAccount**：SaaS 租户隔离与支付账号别名（如 `default`、`second`、`third`）。

## 本地构建

```powershell
docker compose up -d
mvn -q clean package
java -jar target\pay-info-0.1.0-SNAPSHOT.jar
```

使用提供的服务器 `192.168.16.100` 时，启用 `server` 配置文件：

```powershell
mvn -q clean package
java -jar target\pay-info-0.1.0-SNAPSHOT.jar --spring.profiles.active=server
```

`server` 配置文件指向 MySQL `192.168.16.100:3306/pay_info`，启用 JDBC 批量重写。详见 `docs/server-deployment.md`。

首次运行前初始化 MySQL：

```powershell
mysql -h 192.168.16.100 -uroot -p < src\main\resources\db\init\mysql\001_bootstrap_pay_info.sql
```

启用双写时初始化 PostgreSQL：

```powershell
psql -h 192.168.16.100 -U postgres -f src\main\resources\db\init\postgresql\001_bootstrap_pay_info.sql
```

`server` 配置文件默认使用 MySQL `root/root_password` 和 PostgreSQL
`postgres/postgres_password`（位于 `192.168.16.100`）。该配置文件中 PostgreSQL 双写默认开启，
可通过环境变量关闭以实现紧急隔离：

```powershell
$env:POSTGRES_DUAL_WRITE_ENABLED = "false"
```

## 运行时开关

T+1 拉取调度默认关闭。仅在配置好支付 SDK 凭证和租户 ID 后启用：

```powershell
$env:PAYMENT_BILL_T1_PULL_ENABLED = "true"
$env:PAYMENT_BILL_T1_PULL_TENANTS = "tenant-a,tenant-b"
$env:PAYMENT_BILL_T1_PULL_TARGETS = "default:WECHAT_PAY,second:WECHAT_PAY,default:ALIPAY,default:HUIFU"
```

默认调度为 `0 0 12 * * *`（`Asia/Shanghai` 时区），即 T+1 中午 12:00 拉取前一日账单。
若未配置 `PAYMENT_BILL_T1_PULL_TARGETS`，旧版 `PAYMENT_BILL_T1_PULL_CHANNELS`
设置仍然生效，从 `default` 支付账号拉取对应渠道。

RocketMQ 处理同样为按需启用：

```powershell
$env:ROCKETMQ_PAYMENT_BILL_ENABLED = "true"
$env:ROCKETMQ_ENDPOINTS = "localhost:8081"
```

使用提供的 RocketMQ 5.3.1 compose 时，需先添加 RocketMQ Proxy 再启用消费者。
当前 compose 暴露了 nameserver、broker 和 dashboard，但 RocketMQ 5 Java 客户端的端点
必须指向 Proxy 端点而非 dashboard。就绪的 compose 片段位于 `infra/rocketmq-proxy.compose.yml`。

## 服务器测试

```powershell
.\scripts\test-server-connectivity.ps1
.\scripts\run-server-integration-tests.ps1
.\scripts\run-server-load-test.ps1 -Rows 100000
.\scripts\run-live-gateway-tests.ps1 -Channels WECHAT_PAY,ALIPAY,HUIFU
```

这些测试为可选。常规 `mvn -q test` 保持离线，不调用支付平台。
实时网关测试仅加载官方 SDK 适配器，不需要 MySQL。

配置好凭证后，可回填最近三个月数据到两个数据库：

```powershell
.\scripts\run-live-backfill.ps1 -TenantId "live-payment-recon"
```

默认回填计划覆盖 `default` 和 `second` 支付宝账号、`default`/`second`/`third`
微信支付账号以及 `default` 汇付 AdaPay 账号。每行账单存储 `channel` 和
`source_account`，因此在两个数据库中均可查询来源平台和支付账号。

## 支付 SDK 凭证

```powershell
# 支付宝
$env:ALIPAY_APP_ID = ""
$env:ALIPAY_MERCHANT_PRIVATE_KEY = ""
$env:ALIPAY_PUBLIC_KEY = ""

# 微信支付
$env:WXPAY_APP_ID = ""
$env:WXPAY_MCH_ID = ""
$env:WXPAY_MCH_KEY = ""
$env:WXPAY_MERCHANT_SERIAL_NUMBER = ""
$env:WXPAY_PRIVATE_KEY = ""

# 汇付 AdaPay
$env:ADAPAY_API_KEY = ""
$env:ADAPAY_APP_ID = ""
$env:ADAPAY_RSA_PRIVATE_KEY = ""
$env:ADAPAY_RSA_PUBLIC_KEY = ""
```

代码同时兼容旧版属性名，如 `alipay.appId`、`alipay.merchantPrivateKey`、
`alipay.alipayPublicKey`、`wxpay.appId`、`wxpay.mchId`、`wxpay.mchKey`。
对于微信支付，`wxpay.mchKey` 被视为 APIv2 密钥，用于旧版 `downloadbill` 端点。
若配置了 APIv3 证书序列号、商户私钥和 APIv3 密钥，适配器将使用官方 APIv3 SDK 路径。

`adapay.api-key`、`adapay.app-id` 和 `adapay.rsa-private-key` 用于汇付 AdaPay 适配器，
由官方 AdaPay Java SDK 驱动。

## 项目结构

```
src/main/java/com/payinfo/sync/
├── PayInfoApplication.java              # Spring Boot 启动类
├── application/                         # 应用层
│   ├── command/                         # 命令对象（PullPaymentBillCommand 等）
│   ├── dto/                             # 数据传输对象
│   ├── message/                         # 消息定义
│   ├── port/outbound/                   # 输出端口（Hexagonal 架构）
│   ├── service/                         # 应用服务（编排用例）
│   └── tenant/                          # 租户上下文
├── domain/                              # 领域层
│   ├── model/
│   │   ├── bill/                        # PaymentBill 聚合根、状态机
│   │   ├── payment/                     # PaymentChannel、SourceAccount 等
│   │   └── tenant/                      # TenantId 值对象
│   └── shared/                          # 领域异常
├── infrastructure/                      # 基础设施层
│   ├── adapter/payment/                 # 支付网关适配器
│   │   ├── alipay/                      # 支付宝 SDK 适配器
│   │   ├── wechat/                      # 微信支付 SDK 适配器（APIv3/v2）
│   │   ├── adapay/                      # 汇付 AdaPay SDK 适配器
│   │   ├── bill/                        # 通用账单解析/获取
│   │   └── config/                      # 凭证解析器与网关属性
│   ├── config/                          # Spring 配置（数据源、Jackson 等）
│   ├── messaging/rocketmq/              # RocketMQ 5 Pop 消费者与生产者
│   ├── persistence/jdbc/                # JDBC 仓储（MySQL 主库 + PG 镜像）
│   └── resilience/                      # 重试执行器
├── interfaces/                          # 接口层
│   └── scheduler/                       # 定时调度器
```

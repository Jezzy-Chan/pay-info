# Server Deployment Notes

## Runtime Profile

Use the `server` Spring profile for the provided server `192.168.16.100`.

```powershell
mvn -q clean package
java -jar target/pay-info-0.1.0-SNAPSHOT.jar --spring.profiles.active=server
```

The profile uses MySQL `192.168.16.100:3306/pay_info`, user `pay_info_app`, and enables JDBC batch rewriting with a bounded Hikari pool. Override secrets with environment variables instead of editing YAML.

Initialize the database once as a privileged MySQL user:

```powershell
mysql -h 192.168.16.100 -uroot -p < src\main\resources\db\init\mysql\001_bootstrap_pay_info.sql
```

Replace the sample passwords in the bootstrap script before running it on a shared server.

## RocketMQ 5 Pop Mode

The application uses RocketMQ 5.x `SimpleConsumer`, which is the client-side Pop consumption model used here to keep receive batch size at `1`. The provided compose exposes nameservers, brokers, and dashboard, but it does not expose a RocketMQ Proxy endpoint. Keep `ROCKETMQ_PAYMENT_BILL_ENABLED=false` until a RocketMQ 5 Proxy is added and `ROCKETMQ_ENDPOINTS` points to that proxy endpoint.

Add the proxy service from `infra/rocketmq-proxy.compose.yml` to the server compose directory, then start it with the original compose file:

```bash
docker compose -f docker-compose.yml -f rocketmq-proxy.compose.yml up -d rmqproxy
```

After `192.168.16.100:8081` is reachable, enable RocketMQ in the application:

```powershell
$env:ROCKETMQ_PAYMENT_BILL_ENABLED = "true"
$env:ROCKETMQ_ENDPOINTS = "192.168.16.100:8081"
```

The application now rejects `9876/9877/10911/11911` endpoints at startup because those are nameserver or broker ports, not RocketMQ 5 Proxy ports.

## Hardware Tuning

Given the host is `5900X / 128G RAM / 1T SSD`, the app-side defaults are conservative: `DB_POOL_MAX_SIZE=48`, `ROCKETMQ_PAYMENT_BILL_WORKER_THREADS=12`, and ingestion batch size `1000`. If the actual runtime container is restricted to `6c/32G/200G`, keep these defaults or lower the DB pool to `24`.

## Real Tests

```powershell
.\scripts\test-server-connectivity.ps1
.\scripts\run-server-integration-tests.ps1
.\scripts\run-server-load-test.ps1 -Rows 100000
.\scripts\run-live-gateway-tests.ps1 -Channels WECHAT_PAY,ALIPAY,HUIFU
```

The load and integration tests precheck only MySQL and clean their own `load-*` and `it-*` tenant rows after execution. The live gateway test uses a minimal Spring context with official SDK adapters only, drains streams to EOF so that SDK integrity checks can run, and requires real Alipay, WeChat Pay, and AdaPay credentials in environment variables.

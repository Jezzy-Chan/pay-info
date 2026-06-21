package com.payinfo.sync.integration;

import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.bill.PaymentBillStatus;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.RawPayload;
import com.payinfo.sync.domain.model.tenant.TenantId;
import com.payinfo.sync.infrastructure.config.JdbcDataSourceConfig.PostgresqlJdbcAccess;
import com.payinfo.sync.infrastructure.persistence.jdbc.PaymentBillJdbcRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "sync.bill.rocketmq.enabled=false",
        "sync.bill.t1-pull.enabled=false"
})
@ActiveProfiles("server")
@EnabledIfSystemProperty(named = "payinfo.integration.enabled", matches = "true")
class ServerBackedPaymentBillIntegrationTest {

    @Autowired
    private PaymentBillJdbcRepository repository;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectProvider<PostgresqlJdbcAccess> postgresqlJdbcAccessProvider;

    @Test
    void mysqlInsertDeduplicatesAndCasMovesState() {
        LocalDate tradeDate = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1);
        String tenantId = "it-" + UUID.randomUUID();
        String sourceAccount = "it-huifu";
        String gatewayTradeNo = "gw-" + UUID.randomUUID();
        try {
            PaymentBill bill = PaymentBill.init(
                    tenantId,
                    sourceAccount,
                    tradeDate,
                    PaymentChannel.HUIFU,
                    gatewayTradeNo,
                    "order-" + UUID.randomUUID(),
                    "payer-it",
                    clock.instant(),
                    new BigDecimal("12.3400"),
                    "CNY",
                    "server integration",
                    RawPayload.fromJson("{\"source\":\"integration\",\"gatewayTradeNo\":\"" + gatewayTradeNo + "\"}"),
                    clock
            );

            try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of(tenantId))) {
                assertThat(repository.saveAllIdempotently(List.of(bill))).isEqualTo(1);
                assertThat(repository.saveAllIdempotently(List.of(bill))).isZero();
                assertPostgresqlMirrorVisibleIfEnabled(tenantId, sourceAccount, tradeDate, gatewayTradeNo);

                PaymentBill found = repository.findByIdentity(tenantId, sourceAccount, tradeDate, PaymentChannel.HUIFU, gatewayTradeNo)
                        .orElseThrow();
                assertThat(found.status()).isEqualTo(PaymentBillStatus.INIT);

                long expectedVersion = found.version();
                found.markProcessed(expectedVersion, clock);
                assertThat(repository.saveTerminalTransition(found, expectedVersion)).isTrue();
                assertThat(repository.saveTerminalTransition(found, expectedVersion)).isFalse();
                assertPostgresqlMirrorStatusIfEnabled(tenantId, sourceAccount, tradeDate, gatewayTradeNo, PaymentBillStatus.PROCESSED);
            }
        } finally {
            cleanupTenantRows(tenantId, tradeDate);
        }
    }

    private void assertPostgresqlMirrorVisibleIfEnabled(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            String gatewayTradeNo
    ) {
        PostgresqlJdbcAccess access = postgresqlJdbcAccessProvider.getIfAvailable();
        if (access == null) {
            return;
        }
        Integer count = access.jdbcTemplate().queryForObject(
                """
                        select count(*)
                        from pay_recon.payment_bill
                        where tenant_id = ?
                          and source_account = ?
                          and trade_date = ?
                          and channel = 'HUIFU'
                          and gateway_trade_no = ?
                        """,
                Integer.class,
                tenantId,
                sourceAccount,
                tradeDate,
                gatewayTradeNo
        );
        assertThat(count).isEqualTo(1);
    }

    private void assertPostgresqlMirrorStatusIfEnabled(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            String gatewayTradeNo,
            PaymentBillStatus expectedStatus
    ) {
        PostgresqlJdbcAccess access = postgresqlJdbcAccessProvider.getIfAvailable();
        if (access == null) {
            return;
        }
        String status = access.jdbcTemplate().queryForObject(
                """
                        select bill_status
                        from pay_recon.payment_bill
                        where tenant_id = ?
                          and source_account = ?
                          and trade_date = ?
                          and channel = 'HUIFU'
                          and gateway_trade_no = ?
                        """,
                String.class,
                tenantId,
                sourceAccount,
                tradeDate,
                gatewayTradeNo
        );
        assertThat(status).isEqualTo(expectedStatus.name());
    }

    private void cleanupTenantRows(String tenantId, LocalDate tradeDate) {
        // 集成测试只验证链路，必须同时清理双写库，避免真实服务器残留测试租户数据。
        jdbcTemplate.update("delete from payment_bill where tenant_id = ? and trade_date = ?", tenantId, tradeDate);
        PostgresqlJdbcAccess access = postgresqlJdbcAccessProvider.getIfAvailable();
        if (access != null) {
            access.jdbcTemplate().update(
                    "delete from pay_recon.payment_bill where tenant_id = ? and trade_date = ?",
                    tenantId,
                    tradeDate
            );
        }
    }
}

package com.payinfo.sync.integration;

import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.application.service.PaymentBillStreamingIngestionService;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.tenant.TenantId;
import com.payinfo.sync.infrastructure.config.JdbcDataSourceConfig.PostgresqlJdbcAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.BufferedWriter;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "sync.bill.rocketmq.enabled=false",
        "sync.bill.t1-pull.enabled=false"
})
@ActiveProfiles("server")
@EnabledIfSystemProperty(named = "payinfo.load.enabled", matches = "true")
class PaymentBillServerLoadTest {

    private static final DateTimeFormatter PAID_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private PaymentBillStreamingIngestionService ingestionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectProvider<PostgresqlJdbcAccess> postgresqlJdbcAccessProvider;

    @Test
    void streamLargeZipIntoServerDatabaseWithoutRetainingRows() throws Exception {
        int rows = Integer.getInteger("payinfo.load.rows", 100_000);
        LocalDate tradeDate = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1);
        String tenantId = "load-" + UUID.randomUUID();
        Path zipFile = Files.createTempFile("payinfo-load-", ".zip");
        try {
            writeAdapayZip(zipFile, tradeDate, tenantId, rows);
            try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of(tenantId));
                 InputStream inputStream = Files.newInputStream(zipFile)) {
                PaymentBillIngestionResult result = ingestionService.ingest(
                        tenantId,
                        "load-huifu",
                        PaymentChannel.HUIFU,
                        tradeDate,
                        inputStream
                );
                assertThat(result.parsedRows()).isEqualTo(rows);
                assertThat(result.insertedRows()).isEqualTo(rows);
                assertThat(result.invalidRows()).isZero();
            }
        } finally {
            cleanupTenantRows(tenantId, tradeDate);
            Files.deleteIfExists(zipFile);
        }
    }

    private void cleanupTenantRows(String tenantId, LocalDate tradeDate) {
        // 压测会写入大量数据，双库清理可以避免重复压测后污染容量评估。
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

    private static void writeAdapayZip(Path zipFile, LocalDate tradeDate, String tenantId, int rows) throws Exception {
        try (ZipOutputStream zipOutputStream = new ZipOutputStream(Files.newOutputStream(zipFile), StandardCharsets.UTF_8);
             BufferedWriter writer = new BufferedWriter(new java.io.OutputStreamWriter(zipOutputStream, StandardCharsets.UTF_8))) {
            zipOutputStream.putNextEntry(new ZipEntry("adapay-load.csv"));
            writer.write("payment_id,order_no,amount,succeed_time,trade_status,buyer_user_id,remark,currency\n");
            LocalDateTime baseTime = tradeDate.atTime(12, 0);
            for (int index = 0; index < rows; index++) {
                writer.write("PAY-");
                writer.write(tenantId);
                writer.write("-");
                writer.write(Integer.toString(index));
                writer.write(",ORDER-");
                writer.write(tenantId);
                writer.write("-");
                writer.write(Integer.toString(index));
                writer.write(",");
                writer.write(amount(index));
                writer.write(",");
                writer.write(PAID_AT.format(baseTime.plusSeconds(index % 3600)));
                writer.write(",SUCCEEDED,payer-load,load-test,CNY\n");
            }
            writer.flush();
            zipOutputStream.closeEntry();
        }
    }

    private static String amount(int index) {
        return BigDecimal.valueOf(100L + (index % 10_000), 2)
                .setScale(4)
                .toPlainString();
    }
}

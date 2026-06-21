package com.payinfo.sync.integration;

import com.payinfo.sync.application.command.PaymentBillPullTarget;
import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.application.service.PaymentBillT1PullService;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.tenant.TenantId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "sync.bill.rocketmq.enabled=false",
        "sync.bill.t1-pull.enabled=false"
})
@ActiveProfiles("server")
@EnabledIfSystemProperty(named = "payinfo.gateway.backfill.enabled", matches = "true")
class PaymentGatewayBackfillIntegrationTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentGatewayBackfillIntegrationTest.class);
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired
    private PaymentBillT1PullService pullService;

    @Test
    void backfillRecentPaymentGatewayBillsIntoDatabase() {
        BackfillWindow window = backfillWindow();
        String tenantId = System.getProperty("payinfo.gateway.backfill.tenant-id", "live-payment-recon");
        List<PaymentBillPullTarget> targets = backfillTargets();
        boolean failOnAnyFailure = Boolean.getBoolean("payinfo.gateway.backfill.fail-on-any-failure");
        List<String> failures = new ArrayList<>();
        long successDays = 0;

        for (LocalDate tradeDate = window.startDate(); !tradeDate.isAfter(window.endDate()); tradeDate = tradeDate.plusDays(1)) {
            for (PaymentBillPullTarget target : targets) {
                try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of(tenantId))) {
                    PaymentBillIngestionResult result = pullService.pullAndIngest(
                            target.toCommand(tenantId, tradeDate)
                    );
                    successDays++;
                    LOGGER.info("Live payment bill backfill finished. tenant={}, sourceAccount={}, channel={}, tradeDate={}, parsed={}, inserted={}, ignored={}, invalid={}",
                            tenantId, target.sourceAccount(), target.channel(), tradeDate, result.parsedRows(),
                            result.insertedRows(), result.ignoredRows(), result.invalidRows());
                } catch (RuntimeException ex) {
                    String failure = target.sourceAccount() + ":" + target.channel() + ":" + tradeDate + ":" + ex.getMessage();
                    failures.add(failure);
                    LOGGER.warn("Live payment bill backfill failed. tenant={}, sourceAccount={}, channel={}, tradeDate={}, error={}",
                            tenantId, target.sourceAccount(), target.channel(), tradeDate, ex.getMessage(), ex);
                    if (failOnAnyFailure) {
                        throw ex;
                    }
                }
            }
        }

        assertThat(successDays)
                .as("At least one account/day must be backfilled. failures=%s", String.join(" | ", failures))
                .isPositive();
        if (failOnAnyFailure) {
            assertThat(failures).isEmpty();
        }
    }

    private static BackfillWindow backfillWindow() {
        LocalDate today = LocalDate.now(DEFAULT_ZONE);
        LocalDate startDate = localDateProperty("payinfo.gateway.backfill.start-date", today.minusMonths(3));
        LocalDate endDate = localDateProperty("payinfo.gateway.backfill.end-date", today.minusDays(1));
        if (endDate.isAfter(today.minusDays(1))) {
            throw new IllegalArgumentException("Backfill end date must not be later than yesterday.");
        }
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("Backfill start date must not be after end date.");
        }
        return new BackfillWindow(startDate, endDate);
    }

    private static List<PaymentBillPullTarget> backfillTargets() {
        String plan = System.getProperty("payinfo.gateway.backfill.plan", "");
        if (plan.isBlank()) {
            throw new IllegalArgumentException("payinfo.gateway.backfill.plan must not be blank, e.g. default:ALIPAY,second:ALIPAY,default:HUIFU.");
        }
        return PaymentBillPullTarget.parsePlan(plan);
    }

    private static LocalDate localDateProperty(String name, LocalDate defaultValue) {
        String value = System.getProperty(name);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return LocalDate.parse(value.trim());
    }

    private record BackfillWindow(LocalDate startDate, LocalDate endDate) {
    }
}

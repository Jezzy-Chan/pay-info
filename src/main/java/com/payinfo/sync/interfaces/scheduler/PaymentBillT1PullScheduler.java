package com.payinfo.sync.interfaces.scheduler;

import com.payinfo.sync.application.command.PaymentBillPullTarget;
import com.payinfo.sync.application.port.outbound.ClusterLeasePort;
import com.payinfo.sync.application.service.PaymentBillT1PullService;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.tenant.TenantId;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Component
@ConditionalOnProperty(prefix = "sync.bill.t1-pull", name = "enabled", havingValue = "true")
public class PaymentBillT1PullScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentBillT1PullScheduler.class);

    private final PaymentBillProperties properties;
    private final PaymentBillT1PullService pullService;
    private final ClusterLeasePort clusterLeasePort;

    public PaymentBillT1PullScheduler(
            PaymentBillProperties properties,
            PaymentBillT1PullService pullService,
            ClusterLeasePort clusterLeasePort
    ) {
        this.properties = properties;
        this.pullService = pullService;
        this.clusterLeasePort = clusterLeasePort;
    }

    /**
     * Pulls yesterday's bills for configured tenants and channels.
     */
    @Scheduled(cron = "${sync.bill.t1-pull.cron:0 0 12 * * *}", zone = "${sync.bill.t1-pull.zone:Asia/Shanghai}")
    public void pullYesterdayBills() {
        ZoneId zoneId = ZoneId.of(properties.getT1Pull().getZone());
        LocalDate tradeDate = LocalDate.now(zoneId).minusDays(1);
        List<PaymentBillPullTarget> targets;
        try {
            targets = properties.getT1Pull().pullTargets();
        } catch (RuntimeException ex) {
            LOGGER.error("Payment bill T+1 pull target configuration is invalid.", ex);
            return;
        }
        for (String tenantId : properties.getT1Pull().getTenantIds()) {
            if (tenantId == null || tenantId.isBlank()) {
                continue;
            }
            for (PaymentBillPullTarget target : targets) {
                pullOne(tenantId.trim(), target, tradeDate);
            }
        }
    }

    private void pullOne(String tenantId, PaymentBillPullTarget target, LocalDate tradeDate) {
        String leaseName = leaseName(tenantId, target, tradeDate);
        if (!clusterLeasePort.tryAcquire(leaseName, properties.getCluster().getT1PullLeaseTtl())) {
            LOGGER.info("Payment bill T+1 pull skipped because another node owns the lease. lease={}", leaseName);
            return;
        }
        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of(tenantId))) {
            pullService.pullAndIngest(target.toCommand(tenantId, tradeDate));
        } catch (RuntimeException ex) {
            // A single tenant/channel failure must not block the whole noon T+1 batch.
            LOGGER.error("Payment bill T+1 pull failed. tenant={}, sourceAccount={}, channel={}, tradeDate={}",
                    tenantId, target.sourceAccount(), target.channel(), tradeDate, ex);
        }
    }

    private static String leaseName(String tenantId, PaymentBillPullTarget target, LocalDate tradeDate) {
        return "payment-bill:t1:" + tenantId + ":" + target.sourceAccount() + ":"
                + target.channel().name() + ":" + tradeDate;
    }
}

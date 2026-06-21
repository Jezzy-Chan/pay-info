package com.payinfo.sync.application.service;

import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.application.port.outbound.PaymentBillFileParsingPort;
import com.payinfo.sync.application.port.outbound.PaymentBillIngestionPort;
import com.payinfo.sync.application.port.outbound.PaymentBillProcessMessagePort;
import com.payinfo.sync.application.port.outbound.PaymentBillRepositoryPort;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;

@Service
public class PaymentBillStreamingIngestionService implements PaymentBillIngestionPort {

    private final PaymentBillFileParsingPort parsingPort;
    private final PaymentBillRepositoryPort repository;
    private final PaymentBillProcessMessagePort processMessagePort;

    public PaymentBillStreamingIngestionService(
            PaymentBillFileParsingPort parsingPort,
            PaymentBillRepositoryPort repository,
            PaymentBillProcessMessagePort processMessagePort
    ) {
        this.parsingPort = parsingPort;
        this.repository = repository;
        this.processMessagePort = processMessagePort;
    }

    /**
     * Streams, saves, and dispatches one tenant-scoped bill file.
     *
     * @param tenantId tenant id bound by the use case
     * @param sourceAccount payment account alias used to resolve and audit source credentials
     * @param channel normalized payment channel
     * @param tradeDate source trade date and database partition key
     * @param billInputStream official SDK bill stream
     * @return bounded ingestion statistics
     */
    @Override
    public PaymentBillIngestionResult ingest(
            String tenantId,
            String sourceAccount,
            PaymentChannel channel,
            LocalDate tradeDate,
            InputStream billInputStream
    ) {
        TenantContext.requireMatching(tenantId);
        return parsingPort.parse(tenantId, sourceAccount, channel, tradeDate, billInputStream, this::flushBatch);
    }

    private int flushBatch(List<PaymentBill> bills) {
        int inserted = repository.saveAllIdempotently(bills);
        // 消息发布归应用层编排，避免 ACL 解析适配器知道后续处理拓扑。
        processMessagePort.publish(bills);
        return inserted;
    }
}

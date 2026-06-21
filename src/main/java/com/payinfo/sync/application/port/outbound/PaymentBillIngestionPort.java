package com.payinfo.sync.application.port.outbound;

import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.domain.model.payment.PaymentChannel;

import java.io.InputStream;
import java.time.LocalDate;

public interface PaymentBillIngestionPort {

    /**
     * Streams and ingests one tenant-scoped bill file through the ACL parser.
     *
     * @param tenantId tenant id bound by the use case
     * @param sourceAccount payment account alias used to resolve and audit source credentials
     * @param channel normalized payment channel
     * @param tradeDate source trade date and database partition key
     * @param billInputStream official SDK bill stream
     * @return bounded ingestion statistics
     */
    PaymentBillIngestionResult ingest(
            String tenantId,
            String sourceAccount,
            PaymentChannel channel,
            LocalDate tradeDate,
            InputStream billInputStream
    );
}

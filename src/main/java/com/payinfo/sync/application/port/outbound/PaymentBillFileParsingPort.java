package com.payinfo.sync.application.port.outbound;

import com.payinfo.sync.application.dto.PaymentBillIngestionResult;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.payment.PaymentChannel;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;

public interface PaymentBillFileParsingPort {

    /**
     * Streams one provider bill file and emits bounded aggregate batches.
     *
     * @param tenantId tenant id bound by the use case
     * @param sourceAccount payment account alias used to audit bill origin
     * @param channel normalized payment channel
     * @param tradeDate source trade date and database partition key
     * @param billInputStream official SDK bill stream
     * @param batchSink application-owned batch sink
     * @return bounded ingestion statistics
     */
    PaymentBillIngestionResult parse(
            String tenantId,
            String sourceAccount,
            PaymentChannel channel,
            LocalDate tradeDate,
            InputStream billInputStream,
            BatchSink batchSink
    );

    @FunctionalInterface
    interface BatchSink {

        /**
         * Persists and publishes one immutable parsed batch.
         *
         * @param bills parsed payment bill aggregates
         * @return inserted row count, excluding duplicate identities
         */
        int flush(List<PaymentBill> bills);
    }
}

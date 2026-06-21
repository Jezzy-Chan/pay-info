package com.payinfo.sync.application.port.outbound;

import com.payinfo.sync.application.message.PaymentBillProcessMessage;
import com.payinfo.sync.domain.model.bill.PaymentBill;

import java.time.Duration;
import java.util.List;

public interface PaymentBillProcessMessagePort {

    /**
     * Publishes bounded bill process messages after streaming persistence.
     *
     * @param bills bills from the same bounded ingestion batch
     */
    void publish(List<PaymentBill> bills);

    /**
     * Publishes one delayed retry after a recoverable concurrent processing conflict.
     *
     * @param message bill identity with incremented retry attempt
     * @param delay broker-side delay duration
     */
    void publishDelayedRetry(PaymentBillProcessMessage message, Duration delay);
}

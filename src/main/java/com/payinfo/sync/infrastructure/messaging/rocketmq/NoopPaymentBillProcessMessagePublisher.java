package com.payinfo.sync.infrastructure.messaging.rocketmq;

import com.payinfo.sync.application.message.PaymentBillProcessMessage;
import com.payinfo.sync.application.port.outbound.PaymentBillProcessMessagePort;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

@Component
@ConditionalOnProperty(prefix = "sync.bill.rocketmq", name = "enabled", havingValue = "false", matchIfMissing = true)
public class NoopPaymentBillProcessMessagePublisher implements PaymentBillProcessMessagePort {

    /**
     * Ignores publish requests when RocketMQ integration is deliberately disabled.
     *
     * @param bills bills from the same bounded ingestion batch
     */
    @Override
    public void publish(List<PaymentBill> bills) {
        // Local and server load tests can verify ingestion without a broker; production enables RocketMQ.
    }

    /**
     * Ignores delayed retry requests when RocketMQ integration is deliberately disabled.
     *
     * @param message bill identity with incremented retry attempt
     * @param delay broker-side delay duration
     */
    @Override
    public void publishDelayedRetry(PaymentBillProcessMessage message, Duration delay) {
        // Keeping the no-op adapter explicit avoids leaking RocketMQ conditionals into use cases.
    }
}

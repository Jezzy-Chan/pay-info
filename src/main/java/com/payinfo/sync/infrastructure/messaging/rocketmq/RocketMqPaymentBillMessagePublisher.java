package com.payinfo.sync.infrastructure.messaging.rocketmq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payinfo.sync.application.message.PaymentBillProcessMessage;
import com.payinfo.sync.application.port.outbound.PaymentBillProcessMessagePort;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Component
@ConditionalOnBean(Producer.class)
public class RocketMqPaymentBillMessagePublisher implements PaymentBillProcessMessagePort {

    private static final String DEFAULT_TAG = "payment-bill";

    private final ClientServiceProvider provider;
    private final Producer producer;
    private final PaymentBillProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RocketMqPaymentBillMessagePublisher(
            ClientServiceProvider provider,
            Producer producer,
            PaymentBillProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.provider = provider;
        this.producer = producer;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Publishes one process message per bill identity from a bounded ingestion batch.
     *
     * @param bills bills from the same bounded ingestion batch
     */
    @Override
    public void publish(List<PaymentBill> bills) {
        for (PaymentBill bill : bills) {
            publish(PaymentBillProcessMessage.from(bill), Duration.ZERO);
        }
    }

    /**
     * Publishes a retry message with RocketMQ delivery timestamp delay.
     *
     * @param message bill identity and retry attempt
     * @param delay broker-side delay duration
     */
    @Override
    public void publishDelayedRetry(PaymentBillProcessMessage message, Duration delay) {
        publish(message, delay);
    }

    private void publish(PaymentBillProcessMessage message, Duration delay) {
        Objects.requireNonNull(message, "message");
        try {
            producer.send(buildMessage(message, delay));
        } catch (ClientException ex) {
            throw new IllegalStateException("RocketMQ payment bill message publish failed.", ex);
        }
    }

    private Message buildMessage(PaymentBillProcessMessage payload, Duration delay) {
        byte[] body = serialize(payload);
        org.apache.rocketmq.client.apis.message.MessageBuilder builder = provider.newMessageBuilder()
                .setTopic(properties.getRocketmq().getTopic())
                .setTag(messageTag())
                .setKeys(payload.tenantId(), payload.sourceAccount(), payload.tradeDate().toString(), payload.channel().name(), payload.gatewayTradeNo())
                .setBody(body);
        if (!delay.isZero() && !delay.isNegative()) {
            builder.setDeliveryTimestamp(Instant.now(clock).plus(delay).toEpochMilli());
        }
        return builder.build();
    }

    private byte[] serialize(PaymentBillProcessMessage payload) {
        try {
            return objectMapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Payment bill process message serialization failed.", ex);
        }
    }

    private String messageTag() {
        String configuredTag = properties.getRocketmq().getTag();
        if (configuredTag == null || configuredTag.isBlank() || "*".equals(configuredTag)) {
            return DEFAULT_TAG;
        }
        return configuredTag;
    }
}

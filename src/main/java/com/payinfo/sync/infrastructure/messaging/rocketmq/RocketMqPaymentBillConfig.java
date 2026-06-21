package com.payinfo.sync.infrastructure.messaging.rocketmq;

import com.payinfo.sync.infrastructure.config.PaymentBillProperties;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.FilterExpressionType;
import org.apache.rocketmq.client.apis.consumer.SimpleConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration
@ConditionalOnProperty(prefix = "sync.bill.rocketmq", name = "enabled", havingValue = "true")
public class RocketMqPaymentBillConfig {

    @Bean
    public ClientServiceProvider rocketMqClientServiceProvider() {
        return ClientServiceProvider.loadService();
    }

    @Bean
    public ClientConfiguration rocketMqClientConfiguration(PaymentBillProperties properties) {
        PaymentBillProperties.RocketMq rocketMq = properties.getRocketmq();
        validateProxyEndpoints(rocketMq.getEndpoints());
        return ClientConfiguration.newBuilder()
                .setEndpoints(rocketMq.getEndpoints())
                .setRequestTimeout(rocketMq.getRequestTimeout())
                .build();
    }

    @Bean
    public SimpleConsumer paymentBillPopSimpleConsumer(
            ClientServiceProvider provider,
            ClientConfiguration clientConfiguration,
            PaymentBillProperties properties
    ) throws org.apache.rocketmq.client.apis.ClientException {
        PaymentBillProperties.RocketMq rocketMq = properties.getRocketmq();
        int batchSize = Math.max(1, rocketMq.getReceiveBatchSize());
        if (batchSize != 1) {
            throw new IllegalStateException("Payment bill Pop consumer requires QoS/Prefetch receiveBatchSize = 1.");
        }
        FilterExpression filterExpression = "*".equals(rocketMq.getTag())
                ? FilterExpression.SUB_ALL
                : new FilterExpression(rocketMq.getTag(), FilterExpressionType.TAG);
        return provider.newSimpleConsumerBuilder()
                .setClientConfiguration(clientConfiguration)
                .setConsumerGroup(rocketMq.getConsumerGroup())
                .setAwaitDuration(rocketMq.getAwaitDuration())
                .setSubscriptionExpressions(Map.of(rocketMq.getTopic(), filterExpression))
                .build();
    }

    @Bean
    public Producer paymentBillRetryProducer(
            ClientServiceProvider provider,
            ClientConfiguration clientConfiguration,
            PaymentBillProperties properties
    ) throws org.apache.rocketmq.client.apis.ClientException {
        return provider.newProducerBuilder()
                .setClientConfiguration(clientConfiguration)
                .setTopics(properties.getRocketmq().getTopic())
                .setMaxAttempts(1)
                .build();
    }

    static void validateProxyEndpoints(String endpoints) {
        if (endpoints == null || endpoints.isBlank()) {
            throw new IllegalStateException("RocketMQ 5 Proxy endpoints must not be blank.");
        }
        String[] candidates = endpoints.split("[,;]");
        for (String candidate : candidates) {
            String endpoint = candidate.trim();
            if (endpoint.endsWith(":9876")
                    || endpoint.endsWith(":9877")
                    || endpoint.endsWith(":10909")
                    || endpoint.endsWith(":10911")
                    || endpoint.endsWith(":11909")
                    || endpoint.endsWith(":11911")) {
                // RocketMQ 5 Java gRPC client must connect to Proxy; nameserver/broker ports fail late and opaquely.
                throw new IllegalStateException("RocketMQ endpoints must point to RocketMQ Proxy, not nameserver or broker: "
                        + endpoint);
            }
        }
    }
}

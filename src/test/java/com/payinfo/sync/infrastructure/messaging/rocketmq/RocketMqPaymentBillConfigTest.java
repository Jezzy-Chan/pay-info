package com.payinfo.sync.infrastructure.messaging.rocketmq;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RocketMqPaymentBillConfigTest {

    @Test
    void rejectsNameserverAndBrokerEndpoints() {
        assertThatThrownBy(() -> RocketMqPaymentBillConfig.validateProxyEndpoints("192.168.16.100:9876"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RocketMQ Proxy");
        assertThatThrownBy(() -> RocketMqPaymentBillConfig.validateProxyEndpoints("192.168.16.100:10911"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("nameserver or broker");
    }

    @Test
    void acceptsProxyEndpoint() {
        assertThatCode(() -> RocketMqPaymentBillConfig.validateProxyEndpoints("192.168.16.100:8081"))
                .doesNotThrowAnyException();
    }
}

package com.payinfo.sync.infrastructure.adapter.payment.bill;

import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OfficialSdkBillFileFetcherTest {

    @Test
    void rejectsNonHttpAlipayBillUrlBeforeOpeningConnection() {
        OfficialSdkBillFileFetcher fetcher = new OfficialSdkBillFileFetcher(new PaymentGatewayProperties());

        assertThatThrownBy(() -> fetcher.fetchAlipay("file:///etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Alipay bill download URL must be http(s)");
    }

    @Test
    void rejectsNonHttpAdapayBillUrlBeforeOpeningConnection() {
        OfficialSdkBillFileFetcher fetcher = new OfficialSdkBillFileFetcher(new PaymentGatewayProperties());

        assertThatThrownBy(() -> fetcher.fetchAdapay("jar:file:///tmp/bill.zip!/bill.csv"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("AdaPay bill download URL must be http(s)");
    }
}

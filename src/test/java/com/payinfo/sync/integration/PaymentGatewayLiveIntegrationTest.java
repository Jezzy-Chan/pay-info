package com.payinfo.sync.integration;

import com.payinfo.sync.application.command.PullPaymentBillCommand;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayCredentialResolver;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayProperties;
import com.payinfo.sync.application.dto.PaymentBillFile;
import com.payinfo.sync.application.port.outbound.PaymentBillFilePullPort;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.infrastructure.adapter.payment.adapay.AdapayPaymentBillFileAdapter;
import com.payinfo.sync.infrastructure.adapter.payment.alipay.AlipayPaymentBillFileAdapter;
import com.payinfo.sync.infrastructure.adapter.payment.bill.OfficialSdkBillFileFetcher;
import com.payinfo.sync.infrastructure.adapter.payment.wechat.WechatPayPaymentBillFileAdapter;
import com.payinfo.sync.infrastructure.resilience.RetryExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "sync.bill.rocketmq.enabled=false",
        "sync.bill.t1-pull.enabled=false"
}, classes = PaymentGatewayLiveIntegrationTest.LiveGatewayTestConfig.class)
@EnabledIfSystemProperty(named = "payinfo.gateway.live.enabled", matches = "true")
class PaymentGatewayLiveIntegrationTest {

    @Autowired
    private List<PaymentBillFilePullPort> pullPorts;

    @Test
    void officialSdkAdaptersDownloadRealT1Bills() throws Exception {
        LocalDate tradeDate = LocalDate.parse(System.getProperty(
                "payinfo.gateway.live.trade-date",
                LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1).toString()
        ));
        String tenantId = System.getProperty("payinfo.gateway.live.tenant", "default");
        String sourceAccount = System.getProperty("payinfo.gateway.live.source-account", "default");
        for (PaymentChannel channel : enabledChannels()) {
            PaymentBillFilePullPort pullPort = pullPorts.stream()
                    .filter(port -> port.supports(channel))
                    .findFirst()
                    .orElseThrow();
            try (PaymentBillFile billFile = pullPort.pull(new PullPaymentBillCommand(tenantId, channel, tradeDate, sourceAccount))) {
                long bytes = drain(billFile.inputStream());
                billFile.validateAfterRead();
                assertThat(bytes)
                        .as("Downloaded bill must not be empty for " + channel)
                        .isPositive();
            }
        }
    }

    private static List<PaymentChannel> enabledChannels() {
        String channels = System.getProperty("payinfo.gateway.live.channels", "WECHAT_PAY,ALIPAY,HUIFU");
        return Arrays.stream(channels.split(","))
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .map(PaymentChannel::valueOf)
                .toList();
    }

    private static long drain(InputStream inputStream) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = inputStream.read(buffer)) >= 0) {
            total += read;
        }
        return total;
    }

    @TestConfiguration
    @EnableConfigurationProperties(PaymentGatewayProperties.class)
    @Import({
            PaymentGatewayCredentialResolver.class,
            RetryExecutor.class,
            OfficialSdkBillFileFetcher.class,
            AlipayPaymentBillFileAdapter.class,
            WechatPayPaymentBillFileAdapter.class,
            AdapayPaymentBillFileAdapter.class
    })
    static class LiveGatewayTestConfig {
    }
}

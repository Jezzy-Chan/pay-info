package com.payinfo.sync.infrastructure.adapter.payment.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentGatewayCredentialResolverTest {

    @Test
    void requireAlipayAcceptsExistingLegacyPropertyNames() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("alipay.appId", "app-001")
                .withProperty("alipay.merchantPrivateKey", "merchant-private-key")
                .withProperty("alipay.alipayPublicKey", "alipay-public-key");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        PaymentGatewayCredentialResolver.AlipayCredentials credentials =
                resolver.requireAlipay(new PaymentGatewayProperties.AlipaySdk());

        assertThat(credentials.appId()).isEqualTo("app-001");
        assertThat(credentials.merchantPrivateKey()).isEqualTo("merchant-private-key");
        assertThat(credentials.alipayPublicKey()).isEqualTo("alipay-public-key");
    }

    @Test
    void requireAlipayUsesSourceAccountScopedCredentialsWithoutGlobalFallback() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("alipay.appId", "default-app")
                .withProperty("alipay.merchantPrivateKey", "default-private-key")
                .withProperty("alipay.alipayPublicKey", "default-public-key")
                .withProperty("second.alipay.appId", "second-app")
                .withProperty("second.alipay.merchantPrivateKey", "second-private-key")
                .withProperty("second.alipay.alipayPublicKey", "second-public-key");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        PaymentGatewayCredentialResolver.AlipayCredentials credentials =
                resolver.requireAlipay("second", new PaymentGatewayProperties.AlipaySdk());

        assertThat(credentials.appId()).isEqualTo("second-app");
        assertThat(credentials.merchantPrivateKey()).isEqualTo("second-private-key");
        assertThat(credentials.alipayPublicKey()).isEqualTo("second-public-key");
    }

    @Test
    void requireAlipayRejectsMissingSourceAccountScopedCredentials() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("alipay.appId", "default-app")
                .withProperty("alipay.merchantPrivateKey", "default-private-key")
                .withProperty("alipay.alipayPublicKey", "default-public-key");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        assertThatThrownBy(() -> resolver.requireAlipay("second", new PaymentGatewayProperties.AlipaySdk()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("second.alipay.appId");
    }

    @Test
    void requireWechatPayMapsApiV3CompanionsWhenProvided() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("wxpay.appId", "wx-app")
                .withProperty("wxpay.mchId", "mch-001")
                .withProperty("wxpay.apiV3Key", "api-v3-key")
                .withProperty("wxpay.merchantSerialNumber", "serial-001")
                .withProperty("wxpay.privateKey", "merchant-private-key");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        PaymentGatewayCredentialResolver.WechatPayCredentials credentials =
                resolver.requireWechatPay(new PaymentGatewayProperties.WechatPaySdk());

        assertThat(credentials.appId()).isEqualTo("wx-app");
        assertThat(credentials.merchantId()).isEqualTo("mch-001");
        assertThat(credentials.apiV3Key()).isEqualTo("api-v3-key");
        assertThat(credentials.apiV2Key()).isNull();
        assertThat(credentials.merchantSerialNumber()).isEqualTo("serial-001");
        assertThat(credentials.merchantPrivateKey()).isEqualTo("merchant-private-key");
        assertThat(credentials.hasApiV3Credentials()).isTrue();
    }

    @Test
    void requireWechatPayAcceptsApiV2MchKeyOnlyCredentials() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("wxpay.appId", "wx-v2")
                .withProperty("wxpay.mchId", "mch-v2")
                .withProperty("wxpay.mchKey", "api-v2-key");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        PaymentGatewayCredentialResolver.WechatPayCredentials credentials =
                resolver.requireWechatPay(new PaymentGatewayProperties.WechatPaySdk());

        assertThat(credentials.appId()).isEqualTo("wx-v2");
        assertThat(credentials.merchantId()).isEqualTo("mch-v2");
        assertThat(credentials.apiV2Key()).isEqualTo("api-v2-key");
        assertThat(credentials.hasApiV2Credentials()).isTrue();
        assertThat(credentials.hasApiV3Credentials()).isFalse();
    }

    @Test
    void requireWechatPayUsesTenantScopedApiV2MerchantProperties() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("second.wxpay.appId", "wx-second")
                .withProperty("second.wxpay.mchId", "mch-second")
                .withProperty("second.wxpay.mchKey", "api-v2-second");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        PaymentGatewayCredentialResolver.WechatPayCredentials credentials =
                resolver.requireWechatPay("second", new PaymentGatewayProperties.WechatPaySdk());

        assertThat(credentials.appId()).isEqualTo("wx-second");
        assertThat(credentials.merchantId()).isEqualTo("mch-second");
        assertThat(credentials.apiV2Key()).isEqualTo("api-v2-second");
        assertThat(credentials.hasApiV2Credentials()).isTrue();
    }

    @Test
    void requireAdapayAcceptsExistingPropertyNames() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("adapay.api-key", "ada-api-key")
                .withProperty("adapay.app-id", "ada-app-id")
                .withProperty("adapay.rsa-private-key", "ada-private-key")
                .withProperty("adapay.config-key", "tenant-merchant");
        PaymentGatewayCredentialResolver resolver = new PaymentGatewayCredentialResolver(environment);

        PaymentGatewayCredentialResolver.AdapayCredentials credentials =
                resolver.requireAdapay(new PaymentGatewayProperties.AdapaySdk());

        assertThat(credentials.apiKey()).isEqualTo("ada-api-key");
        assertThat(credentials.appId()).isEqualTo("ada-app-id");
        assertThat(credentials.rsaPrivateKey()).isEqualTo("ada-private-key");
        assertThat(credentials.configKey()).isEqualTo("tenant-merchant");
    }
}

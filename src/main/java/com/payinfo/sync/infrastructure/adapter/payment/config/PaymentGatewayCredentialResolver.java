package com.payinfo.sync.infrastructure.adapter.payment.config;

import com.payinfo.sync.domain.model.payment.SourceAccount;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class PaymentGatewayCredentialResolver {

    private final Environment environment;

    public PaymentGatewayCredentialResolver(Environment environment) {
        this.environment = environment;
    }

    /**
     * Resolves Alipay credentials from canonical properties and legacy alipay.* aliases.
     *
     * @param alipay canonical Alipay SDK properties
     * @return resolved credentials
     */
    public AlipayCredentials requireAlipay(PaymentGatewayProperties.AlipaySdk alipay) {
        return requireAlipay(SourceAccount.DEFAULT_VALUE, alipay);
    }

    /**
     * Resolves Alipay credentials for one payment account alias.
     *
     * @param sourceAccount payment account alias used by backfill and schedulers
     * @param alipay canonical Alipay SDK properties
     * @return resolved credentials
     */
    public AlipayCredentials requireAlipay(String sourceAccount, PaymentGatewayProperties.AlipaySdk alipay) {
        SourceAccount account = SourceAccount.of(sourceAccount);
        boolean defaultAccount = account.isDefault();
        AlipayCredentials credentials = new AlipayCredentials(
                defaultAccount
                        ? firstText(alipay.getAppId(), property("alipay.appId", "alipay.app-id"))
                        : sourceAccountProperty(account, "alipay.appId", "alipay.app-id"),
                defaultAccount
                        ? firstText(alipay.getPrivateKey(), property("alipay.merchantPrivateKey", "alipay.merchant-private-key"))
                        : sourceAccountProperty(account, "alipay.merchantPrivateKey", "alipay.merchant-private-key"),
                defaultAccount
                        ? firstText(alipay.getAlipayPublicKey(), property("alipay.alipayPublicKey", "alipay.alipay-public-key"))
                        : sourceAccountProperty(account, "alipay.alipayPublicKey", "alipay.alipay-public-key")
        );
        List<String> missing = new ArrayList<>(3);
        String fieldPrefix = fieldPrefix(account, "alipay");
        addIfBlank(missing, credentials.appId(), fieldPrefix + ".appId");
        addIfBlank(missing, credentials.merchantPrivateKey(), fieldPrefix + ".merchantPrivateKey");
        addIfBlank(missing, credentials.alipayPublicKey(), fieldPrefix + ".alipayPublicKey");
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Alipay SDK credentials are incomplete. Missing: " + String.join(", ", missing));
        }
        return credentials;
    }

    /**
     * Resolves WeChat Pay credentials from canonical properties and wxpay.* aliases.
     *
     * @param wechatPay canonical WeChat Pay SDK properties
     * @return resolved credentials
     */
    public WechatPayCredentials requireWechatPay(PaymentGatewayProperties.WechatPaySdk wechatPay) {
        return requireWechatPay(SourceAccount.DEFAULT_VALUE, wechatPay);
    }

    /**
     * Resolves WeChat Pay credentials for one payment account alias.
     *
     * @param sourceAccount payment account alias used by backfill and schedulers
     * @param wechatPay canonical WeChat Pay SDK properties
     * @return resolved credentials
     */
    public WechatPayCredentials requireWechatPay(String sourceAccount, PaymentGatewayProperties.WechatPaySdk wechatPay) {
        SourceAccount account = SourceAccount.of(sourceAccount);
        boolean defaultAccount = account.isDefault();
        WechatPayCredentials credentials = new WechatPayCredentials(
                defaultAccount
                        ? property("wxpay.appId", "wxpay.app-id")
                        : sourceAccountProperty(account, "wxpay.appId", "wxpay.app-id"),
                defaultAccount
                        ? firstText(wechatPay.getMerchantId(), property("wxpay.mchId", "wxpay.mch-id"))
                        : sourceAccountProperty(account, "wxpay.mchId", "wxpay.mch-id"),
                defaultAccount
                        ? firstText(wechatPay.getMerchantSerialNumber(), property(
                                "wxpay.merchantSerialNumber",
                                "wxpay.merchant-serial-number",
                                "wxpay.certSerialNo",
                                "wxpay.cert-serial-no"
                        ))
                        : sourceAccountProperty(account,
                                "wxpay.merchantSerialNumber",
                                "wxpay.merchant-serial-number",
                                "wxpay.certSerialNo",
                                "wxpay.cert-serial-no"),
                defaultAccount
                        ? firstText(wechatPay.getPrivateKey(), property("wxpay.privateKey", "wxpay.private-key"))
                        : sourceAccountProperty(account, "wxpay.privateKey", "wxpay.private-key"),
                defaultAccount
                        ? firstText(wechatPay.getPrivateKeyPath(), property("wxpay.privateKeyPath", "wxpay.private-key-path"))
                        : sourceAccountProperty(account, "wxpay.privateKeyPath", "wxpay.private-key-path"),
                defaultAccount
                        ? firstText(wechatPay.getApiV3Key(), property(
                                "wxpay.apiV3Key",
                                "wxpay.api-v3-key"
                        ))
                        : sourceAccountProperty(account, "wxpay.apiV3Key", "wxpay.api-v3-key"),
                defaultAccount
                        ? firstText(wechatPay.getApiV2Key(), property(
                                "wxpay.apiV2Key",
                                "wxpay.api-v2-key",
                                "wxpay.mchKey",
                                "wxpay.mch-key"
                        ))
                        : sourceAccountProperty(account, "wxpay.apiV2Key", "wxpay.api-v2-key", "wxpay.mchKey", "wxpay.mch-key")
        );
        if (credentials.hasApiV3Credentials() || credentials.hasApiV2Credentials()) {
            return credentials;
        }
        List<String> missing = new ArrayList<>(4);
        String fieldPrefix = fieldPrefix(account, "wxpay");
        addIfBlank(missing, credentials.merchantId(), fieldPrefix + ".mchId");
        addIfBlank(missing, credentials.appId(), fieldPrefix + ".appId");
        addIfBlank(missing, credentials.apiV2Key(), fieldPrefix + ".mchKey");
        if (isBlank(credentials.merchantSerialNumber())) {
            missing.add(fieldPrefix + ".merchantSerialNumber for APIv3");
        }
        if (isBlank(credentials.merchantPrivateKey()) && isBlank(credentials.merchantPrivateKeyPath())) {
            missing.add(fieldPrefix + ".privateKey or " + fieldPrefix + ".privateKeyPath for APIv3");
        }
        addIfBlank(missing, credentials.apiV3Key(), fieldPrefix + ".apiV3Key for APIv3");
        if (!missing.isEmpty()) {
            throw new IllegalStateException("""
                    WeChat Pay credentials are incomplete. Missing: %s. \
                    Configure either APIv2 appId/mchId/mchKey for downloadbill, or complete APIv3 merchant serial/private key/apiV3Key.""".formatted(String.join(", ", missing)));
        }
        return credentials;
    }

    /**
     * Resolves AdaPay credentials from canonical properties and adapay.* aliases.
     *
     * @param adapay canonical AdaPay SDK properties
     * @return resolved AdaPay credentials
     */
    public AdapayCredentials requireAdapay(PaymentGatewayProperties.AdapaySdk adapay) {
        return requireAdapay(SourceAccount.DEFAULT_VALUE, adapay);
    }

    /**
     * Resolves AdaPay credentials for one payment account alias.
     *
     * @param sourceAccount payment account alias used by backfill and schedulers
     * @param adapay canonical AdaPay SDK properties
     * @return resolved AdaPay credentials
     */
    public AdapayCredentials requireAdapay(String sourceAccount, PaymentGatewayProperties.AdapaySdk adapay) {
        SourceAccount account = SourceAccount.of(sourceAccount);
        boolean defaultAccount = account.isDefault();
        AdapayCredentials credentials = new AdapayCredentials(
                defaultAccount
                        ? firstText(adapay.getApiKey(), property("adapay.api-key", "adapay.apiKey"))
                        : sourceAccountProperty(account, "adapay.api-key", "adapay.apiKey"),
                defaultAccount
                        ? firstText(adapay.getAppId(), property("adapay.app-id", "adapay.appId"))
                        : sourceAccountProperty(account, "adapay.app-id", "adapay.appId"),
                defaultAccount
                        ? firstText(adapay.getRsaPrivateKey(), property("adapay.rsa-private-key", "adapay.rsaPrivateKey"))
                        : sourceAccountProperty(account, "adapay.rsa-private-key", "adapay.rsaPrivateKey"),
                defaultAccount
                        ? firstText(adapay.getRsaPublicKey(), property("adapay.rsa-public-key", "adapay.rsaPublicKey"))
                        : sourceAccountProperty(account, "adapay.rsa-public-key", "adapay.rsaPublicKey"),
                defaultAccount
                        ? firstText(property("adapay.config-key", "adapay.configKey"), adapay.getConfigKey(), SourceAccount.DEFAULT_VALUE)
                        : firstText(sourceAccountProperty(account, "adapay.config-key", "adapay.configKey"), propertyAlias(account))
        );
        List<String> missing = new ArrayList<>(3);
        String fieldPrefix = fieldPrefix(account, "adapay");
        addIfBlank(missing, credentials.apiKey(), fieldPrefix + ".api-key");
        addIfBlank(missing, credentials.appId(), fieldPrefix + ".app-id");
        addIfBlank(missing, credentials.rsaPrivateKey(), fieldPrefix + ".rsa-private-key");
        if (!missing.isEmpty()) {
            throw new IllegalStateException("AdaPay SDK credentials are incomplete. Missing: " + String.join(", ", missing));
        }
        return credentials;
    }

    private String property(String... names) {
        for (String name : names) {
            String value = environment.getProperty(name);
            if (!isBlank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private String sourceAccountProperty(SourceAccount sourceAccount, String... names) {
        String prefix = propertyAlias(sourceAccount);
        String[] prefixedNames = new String[names.length];
        for (int index = 0; index < names.length; index++) {
            prefixedNames[index] = prefix + "." + names[index];
        }
        return property(prefixedNames);
    }

    private static String firstText(String... values) {
        for (String value : values) {
            if (!isBlank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static void addIfBlank(List<String> missing, String value, String fieldName) {
        if (isBlank(value)) {
            missing.add(fieldName);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String fieldPrefix(SourceAccount sourceAccount, String provider) {
        return sourceAccount.isDefault() ? provider : propertyAlias(sourceAccount) + "." + provider;
    }

    private static String propertyAlias(SourceAccount sourceAccount) {
        return sourceAccount.value().toLowerCase(Locale.ROOT);
    }

    public record AlipayCredentials(String appId, String merchantPrivateKey, String alipayPublicKey) {
    }

    public record WechatPayCredentials(
            String appId,
            String merchantId,
            String merchantSerialNumber,
            String merchantPrivateKey,
            String merchantPrivateKeyPath,
            String apiV3Key,
            String apiV2Key
    ) {

        public boolean hasApiV3Credentials() {
            return !isBlank(merchantId)
                    && !isBlank(merchantSerialNumber)
                    && (!isBlank(merchantPrivateKey) || !isBlank(merchantPrivateKeyPath))
                    && !isBlank(apiV3Key);
        }

        public boolean hasApiV2Credentials() {
            return !isBlank(appId) && !isBlank(merchantId) && !isBlank(apiV2Key);
        }
    }

    public record AdapayCredentials(
            String apiKey,
            String appId,
            String rsaPrivateKey,
            String rsaPublicKey,
            String configKey
    ) {
    }
}

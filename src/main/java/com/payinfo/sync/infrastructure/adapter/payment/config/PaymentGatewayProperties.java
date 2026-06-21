package com.payinfo.sync.infrastructure.adapter.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "sync.payment-gateway")
public class PaymentGatewayProperties {

    private final Http http = new Http();
    private final AlipaySdk alipaySdk = new AlipaySdk();
    private final WechatPaySdk wechatPaySdk = new WechatPaySdk();
    private final AdapaySdk adapaySdk = new AdapaySdk();

    public Http getHttp() {
        return http;
    }

    public AlipaySdk getAlipaySdk() {
        return alipaySdk;
    }

    public WechatPaySdk getWechatPaySdk() {
        return wechatPaySdk;
    }

    public AdapaySdk getAdapaySdk() {
        return adapaySdk;
    }

    public static class Http {

        private Duration connectTimeout = Duration.ofSeconds(2);
        private Duration readTimeout = Duration.ofSeconds(5);
        private int maxAttempts = 3;
        private Duration retryBackoff = Duration.ofMillis(300);

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public Duration getRetryBackoff() {
            return retryBackoff;
        }

        public void setRetryBackoff(Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
        }
    }

    public static class AlipaySdk {

        private String serverUrl = "https://openapi.alipay.com/gateway.do";
        private String appId = "";
        private String privateKey = "";
        private String alipayPublicKey = "";
        private String signType = "RSA2";
        private String charset = "UTF-8";
        private String format = "json";
        private String billType = "trade";
        private String secure = "";

        public String getServerUrl() {
            return serverUrl;
        }

        public void setServerUrl(String serverUrl) {
            this.serverUrl = serverUrl;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getPrivateKey() {
            return privateKey;
        }

        public void setPrivateKey(String privateKey) {
            this.privateKey = privateKey;
        }

        public String getAlipayPublicKey() {
            return alipayPublicKey;
        }

        public void setAlipayPublicKey(String alipayPublicKey) {
            this.alipayPublicKey = alipayPublicKey;
        }

        public String getSignType() {
            return signType;
        }

        public void setSignType(String signType) {
            this.signType = signType;
        }

        public String getCharset() {
            return charset;
        }

        public void setCharset(String charset) {
            this.charset = charset;
        }

        public String getFormat() {
            return format;
        }

        public void setFormat(String format) {
            this.format = format;
        }

        public String getBillType() {
            return billType;
        }

        public void setBillType(String billType) {
            this.billType = billType;
        }

        public String getSecure() {
            return secure;
        }

        public void setSecure(String secure) {
            this.secure = secure;
        }
    }

    public static class WechatPaySdk {

        private String merchantId = "";
        private String merchantSerialNumber = "";
        private String privateKey = "";
        private String privateKeyPath = "";
        private String apiV3Key = "";
        private String apiV2Key = "";
        private String subMchId = "";
        private String billType = "ALL";
        private String v2DownloadBillUrl = "https://api.mch.weixin.qq.com/pay/downloadbill";
        private String v2SignType = "MD5";

        public String getMerchantId() {
            return merchantId;
        }

        public void setMerchantId(String merchantId) {
            this.merchantId = merchantId;
        }

        public String getMerchantSerialNumber() {
            return merchantSerialNumber;
        }

        public void setMerchantSerialNumber(String merchantSerialNumber) {
            this.merchantSerialNumber = merchantSerialNumber;
        }

        public String getPrivateKey() {
            return privateKey;
        }

        public void setPrivateKey(String privateKey) {
            this.privateKey = privateKey;
        }

        public String getPrivateKeyPath() {
            return privateKeyPath;
        }

        public void setPrivateKeyPath(String privateKeyPath) {
            this.privateKeyPath = privateKeyPath;
        }

        public String getApiV3Key() {
            return apiV3Key;
        }

        public void setApiV3Key(String apiV3Key) {
            this.apiV3Key = apiV3Key;
        }

        public String getApiV2Key() {
            return apiV2Key;
        }

        public void setApiV2Key(String apiV2Key) {
            this.apiV2Key = apiV2Key;
        }

        public String getSubMchId() {
            return subMchId;
        }

        public void setSubMchId(String subMchId) {
            this.subMchId = subMchId;
        }

        public String getBillType() {
            return billType;
        }

        public void setBillType(String billType) {
            this.billType = billType;
        }

        public String getV2DownloadBillUrl() {
            return v2DownloadBillUrl;
        }

        public void setV2DownloadBillUrl(String v2DownloadBillUrl) {
            this.v2DownloadBillUrl = v2DownloadBillUrl;
        }

        public String getV2SignType() {
            return v2SignType;
        }

        public void setV2SignType(String v2SignType) {
            this.v2SignType = v2SignType;
        }
    }

    public static class AdapaySdk {

        private String apiKey = "";
        private String appId = "";
        private String rsaPrivateKey = "";
        private String rsaPublicKey = "";
        private String configKey = "default";
        private boolean debug = false;
        private String billType = "payment";

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getRsaPrivateKey() {
            return rsaPrivateKey;
        }

        public void setRsaPrivateKey(String rsaPrivateKey) {
            this.rsaPrivateKey = rsaPrivateKey;
        }

        public String getRsaPublicKey() {
            return rsaPublicKey;
        }

        public void setRsaPublicKey(String rsaPublicKey) {
            this.rsaPublicKey = rsaPublicKey;
        }

        public String getConfigKey() {
            return configKey;
        }

        public void setConfigKey(String configKey) {
            this.configKey = configKey;
        }

        public boolean isDebug() {
            return debug;
        }

        public void setDebug(boolean debug) {
            this.debug = debug;
        }

        public String getBillType() {
            return billType;
        }

        public void setBillType(String billType) {
            this.billType = billType;
        }
    }
}

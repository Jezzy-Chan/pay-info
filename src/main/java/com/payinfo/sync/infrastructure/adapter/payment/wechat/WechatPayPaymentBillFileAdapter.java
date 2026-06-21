package com.payinfo.sync.infrastructure.adapter.payment.wechat;

import com.payinfo.sync.application.command.PullPaymentBillCommand;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayCredentialResolver;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayProperties;
import com.payinfo.sync.application.dto.PaymentBillFile;
import com.payinfo.sync.application.port.outbound.PaymentBillFilePullPort;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.infrastructure.resilience.RetryExecutor;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.RSAAutoCertificateConfig;
import com.wechat.pay.java.service.billdownload.BillDownloadServiceExtension;
import com.wechat.pay.java.service.billdownload.DigestBillEntity;
import com.wechat.pay.java.service.billdownload.model.BillType;
import com.wechat.pay.java.service.billdownload.model.GetTradeBillRequest;
import com.wechat.pay.java.service.billdownload.model.TarType;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class WechatPayPaymentBillFileAdapter implements PaymentBillFilePullPort {

    private static final DateTimeFormatter BILL_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter V2_BILL_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final int XML_PROBE_BYTES = 512;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final PaymentGatewayProperties properties;
    private final PaymentGatewayCredentialResolver credentialResolver;
    private final RetryExecutor retryExecutor;
    private final Map<String, BillDownloadServiceExtension> billDownloadServices = new ConcurrentHashMap<>();
    private final HttpClient httpClient;

    public WechatPayPaymentBillFileAdapter(
            PaymentGatewayProperties properties,
            PaymentGatewayCredentialResolver credentialResolver,
            RetryExecutor retryExecutor
    ) {
        this.properties = properties;
        this.credentialResolver = credentialResolver;
        this.retryExecutor = retryExecutor;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getHttp().getConnectTimeout())
                .build();
    }

    /**
     * Returns whether this adapter handles WeChat Pay.
     *
     * @param channel normalized payment channel
     * @return true for WeChat Pay
     */
    @Override
    public boolean supports(PaymentChannel channel) {
        return channel == PaymentChannel.WECHAT_PAY;
    }

    /**
     * Pulls one WeChat Pay T+1 trade bill through APIv3 SDK or APIv2 downloadbill.
     *
     * @param command tenant-scoped bill pull command
     * @return streaming bill file
     */
    @Override
    public PaymentBillFile pull(PullPaymentBillCommand command) {
        PaymentGatewayCredentialResolver.WechatPayCredentials credentials =
                credentialResolver.requireWechatPay(command.sourceAccount(), properties.getWechatPaySdk());
        return retryExecutor.execute(
                "wechatpay.pull-t1-bill-file",
                properties.getHttp().getMaxAttempts(),
                properties.getHttp().getRetryBackoff(),
                ex -> true,
                () -> pullByBestAvailableApi(command, credentials),
                this::failAfterRetries
        );
    }

    private PaymentBillFile pullByBestAvailableApi(
            PullPaymentBillCommand command,
            PaymentGatewayCredentialResolver.WechatPayCredentials credentials
    ) {
        if (credentials.hasApiV3Credentials()) {
            return pullByApiV3Sdk(command, credentials);
        }
        return pullByApiV2DownloadBill(command, credentials);
    }

    private PaymentBillFile pullByApiV3Sdk(
            PullPaymentBillCommand command,
            PaymentGatewayCredentialResolver.WechatPayCredentials credentials
    ) {
        DigestBillEntity billEntity = billDownloadService(credentials).getTradeBill(createApiV3Request(command));
        return PaymentBillFile.of(billEntity.getInputStream(), () -> {
            if (!billEntity.verifyHash()) {
                throw new IllegalStateException("WeChat Pay bill digest verification failed.");
            }
        });
    }

    private PaymentBillFile pullByApiV2DownloadBill(
            PullPaymentBillCommand command,
            PaymentGatewayCredentialResolver.WechatPayCredentials credentials
    ) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(requiredText(
                            properties.getWechatPaySdk().getV2DownloadBillUrl(),
                            "WeChat Pay V2 downloadbill URL"
                    )))
                    .timeout(properties.getHttp().getReadTimeout())
                    .header("Content-Type", "text/xml; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(apiV2RequestXml(command.tradeDate(), credentials),
                            StandardCharsets.UTF_8))
                    .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                closeQuietly(response.body());
                throw new IllegalStateException("WeChat Pay V2 bill download failed with HTTP status " + response.statusCode());
            }
            return PaymentBillFile.of(nonXmlBillStream(response.body()), () -> {
            });
        } catch (IOException ex) {
            throw new IllegalStateException("WeChat Pay V2 bill download failed.", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("WeChat Pay V2 bill download interrupted.", ex);
        }
    }

    private GetTradeBillRequest createApiV3Request(PullPaymentBillCommand command) {
        PaymentGatewayProperties.WechatPaySdk wechatPay = properties.getWechatPaySdk();
        GetTradeBillRequest request = new GetTradeBillRequest();
        request.setBillDate(BILL_DATE.format(command.tradeDate()));
        request.setBillType(BillType.valueOf(requiredEnumText(wechatPay.getBillType(), "WeChat Pay bill type")));
        // The official extension decompresses GZIP before returning the stream; downstream still verifies by magic bytes.
        request.setTarType(TarType.GZIP);
        if (!isBlank(wechatPay.getSubMchId())) {
            request.setSubMchid(wechatPay.getSubMchId());
        }
        return request;
    }

    private String apiV2RequestXml(
            LocalDate tradeDate,
            PaymentGatewayCredentialResolver.WechatPayCredentials credentials
    ) {
        PaymentGatewayProperties.WechatPaySdk wechatPay = properties.getWechatPaySdk();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("appid", credentials.appId());
        params.put("mch_id", credentials.merchantId());
        params.put("nonce_str", nonce());
        params.put("bill_date", V2_BILL_DATE.format(tradeDate));
        params.put("bill_type", requiredText(wechatPay.getBillType(), "WeChat Pay bill type"));
        String signType = requiredEnumText(wechatPay.getV2SignType(), "WeChat Pay V2 sign type");
        if (!"MD5".equals(signType)) {
            params.put("sign_type", signType);
        }
        params.put("sign", sign(params, credentials.apiV2Key(), signType));
        StringBuilder xml = new StringBuilder(256);
        xml.append("<xml>");
        for (Map.Entry<String, String> entry : params.entrySet()) {
            xml.append('<').append(entry.getKey()).append('>')
                    .append("<![CDATA[").append(entry.getValue()).append("]]>")
                    .append("</").append(entry.getKey()).append('>');
        }
        xml.append("</xml>");
        return xml.toString();
    }

    private BillDownloadServiceExtension billDownloadService(PaymentGatewayCredentialResolver.WechatPayCredentials credentials) {
        String cacheKey = credentials.merchantId() + ":" + credentials.merchantSerialNumber();
        return billDownloadServices.computeIfAbsent(cacheKey, ignored -> {
            // Auto-certificate config is stateful; keep one SDK service per merchant certificate identity.
            return new BillDownloadServiceExtension.Builder()
                    .config(createConfig(credentials))
                    .build();
        });
    }

    private Config createConfig(PaymentGatewayCredentialResolver.WechatPayCredentials credentials) {
        RSAAutoCertificateConfig.Builder builder = new RSAAutoCertificateConfig.Builder()
                .merchantId(credentials.merchantId())
                .merchantSerialNumber(credentials.merchantSerialNumber())
                .apiV3Key(credentials.apiV3Key());
        if (!isBlank(credentials.merchantPrivateKey())) {
            builder.privateKey(credentials.merchantPrivateKey());
        } else {
            builder.privateKeyFromPath(credentials.merchantPrivateKeyPath());
        }
        return builder.build();
    }

    private PaymentBillFile failAfterRetries(RuntimeException ex) {
        throw new IllegalStateException("WeChat Pay bill pull failed after retries.", ex);
    }

    private static PushbackInputStream nonXmlBillStream(InputStream responseBody) throws IOException {
        PushbackInputStream inputStream = new PushbackInputStream(responseBody, XML_PROBE_BYTES);
        byte[] probe = inputStream.readNBytes(XML_PROBE_BYTES);
        if (probe.length > 0) {
            inputStream.unread(probe);
        }
        String prefix = new String(probe, StandardCharsets.UTF_8).stripLeading();
        if (prefix.startsWith("<xml")) {
            String errorXml = readSmallUtf8(inputStream);
            closeQuietly(inputStream);
            throw new IllegalStateException("WeChat Pay V2 bill download returned XML error: " + compact(errorXml));
        }
        return inputStream;
    }

    private static String sign(Map<String, String> params, String apiKey, String signType) {
        TreeMap<String, String> sorted = new TreeMap<>(params);
        StringBuilder canonical = new StringBuilder(256);
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if ("sign".equals(entry.getKey()) || isBlank(entry.getValue())) {
                continue;
            }
            if (canonical.length() > 0) {
                canonical.append('&');
            }
            canonical.append(entry.getKey()).append('=').append(entry.getValue());
        }
        canonical.append("&key=").append(requiredText(apiKey, "WeChat Pay APIv2 key"));
        return switch (signType) {
            case "MD5" -> md5(canonical.toString());
            case "HMAC-SHA256" -> hmacSha256(canonical.toString(), apiKey);
            default -> throw new IllegalArgumentException("Unsupported WeChat Pay V2 sign type: " + signType);
        };
    }

    private static String md5(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            return uppercaseHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("MD5 signature calculation failed.", ex);
        }
    }

    private static String hmacSha256(String text, String apiKey) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(apiKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return uppercaseHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 signature calculation failed.", ex);
        }
    }

    private static String nonce() {
        byte[] bytes = new byte[16];
        SECURE_RANDOM.nextBytes(bytes);
        return uppercaseHex(bytes);
    }

    private static String uppercaseHex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        char[] alphabet = "0123456789ABCDEF".toCharArray();
        for (int index = 0; index < bytes.length; index++) {
            int value = bytes[index] & 0xff;
            chars[index * 2] = alphabet[value >>> 4];
            chars[index * 2 + 1] = alphabet[value & 0x0f];
        }
        return new String(chars);
    }

    private static String readSmallUtf8(InputStream inputStream) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream(1024);
        byte[] buffer = new byte[1024];
        int read;
        while ((read = inputStream.read(buffer)) >= 0 && outputStream.size() < 16 * 1024) {
            outputStream.write(buffer, 0, read);
        }
        return outputStream.toString(StandardCharsets.UTF_8);
    }

    private static String compact(String value) {
        return value.replaceAll("\\s+", " ").trim();
    }

    private static String requiredEnumText(String value, String fieldName) {
        return requiredText(value, fieldName).toUpperCase(Locale.ROOT);
    }

    private static String requiredText(String value, String fieldName) {
        if (isBlank(value)) {
            throw new IllegalStateException(fieldName + " must not be blank.");
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static void closeQuietly(InputStream inputStream) {
        if (inputStream == null) {
            return;
        }
        try {
            inputStream.close();
        } catch (IOException ignored) {
            // Best-effort close after provider-side failure response.
        }
    }
}

package com.payinfo.sync.infrastructure.adapter.payment.adapay;

import com.huifu.adapay.Adapay;
import com.huifu.adapay.core.exception.BaseAdaPayException;
import com.huifu.adapay.model.AdapayTools;
import com.huifu.adapay.model.MerConfig;
import com.payinfo.sync.application.command.PullPaymentBillCommand;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayCredentialResolver;
import com.payinfo.sync.infrastructure.adapter.payment.config.PaymentGatewayProperties;
import com.payinfo.sync.application.dto.PaymentBillFile;
import com.payinfo.sync.application.port.outbound.PaymentBillFilePullPort;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.infrastructure.adapter.payment.bill.OfficialSdkBillFileFetcher;
import com.payinfo.sync.infrastructure.resilience.RetryExecutor;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AdapayPaymentBillFileAdapter implements PaymentBillFilePullPort {

    private static final DateTimeFormatter BILL_DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Set<String> BILL_URL_KEYS = Set.of(
            "billdownloadurl", "billurl", "downloadurl", "fileurl", "url"
    );

    private final PaymentGatewayProperties properties;
    private final PaymentGatewayCredentialResolver credentialResolver;
    private final RetryExecutor retryExecutor;
    private final OfficialSdkBillFileFetcher billFileFetcher;
    private final Object sdkInitializationMonitor = new Object();
    private final Set<String> initializedConfigKeys = ConcurrentHashMap.newKeySet();

    public AdapayPaymentBillFileAdapter(
            PaymentGatewayProperties properties,
            PaymentGatewayCredentialResolver credentialResolver,
            RetryExecutor retryExecutor,
            OfficialSdkBillFileFetcher billFileFetcher
    ) {
        this.properties = properties;
        this.credentialResolver = credentialResolver;
        this.retryExecutor = retryExecutor;
        this.billFileFetcher = billFileFetcher;
    }

    /**
     * Returns whether this adapter handles Huifu-family AdaPay bills.
     *
     * @param channel normalized payment channel
     * @return true for Huifu-family AdaPay
     */
    @Override
    public boolean supports(PaymentChannel channel) {
        return channel == PaymentChannel.HUIFU;
    }

    /**
     * Pulls one AdaPay T+1 bill through the official AdaPay SDK.
     *
     * @param command tenant-scoped bill pull command
     * @return streaming bill file
     */
    @Override
    public PaymentBillFile pull(PullPaymentBillCommand command) {
        PaymentGatewayCredentialResolver.AdapayCredentials credentials =
                credentialResolver.requireAdapay(command.sourceAccount(), properties.getAdapaySdk());
        return retryExecutor.execute(
                "adapay.sdk.pull-t1-bill-file",
                properties.getHttp().getMaxAttempts(),
                properties.getHttp().getRetryBackoff(),
                ex -> true,
                () -> pullBySdk(command, credentials),
                this::failAfterRetries
        );
    }

    private PaymentBillFile pullBySdk(
            PullPaymentBillCommand command,
            PaymentGatewayCredentialResolver.AdapayCredentials credentials
    ) {
        initializeSdk(credentials);
        String downloadUrl = queryDownloadUrl(command.tradeDate().format(BILL_DATE), credentials);
        InputStream inputStream = billFileFetcher.fetchAdapay(downloadUrl);
        return PaymentBillFile.of(inputStream, () -> {
        });
    }

    private String queryDownloadUrl(
            String tradeDate,
            PaymentGatewayCredentialResolver.AdapayCredentials credentials
    ) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("app_id", credentials.appId());
        request.put("bill_date", tradeDate);
        request.put("bill_type", requiredText(properties.getAdapaySdk().getBillType(), "AdaPay bill type"));
        request.put("adapay_connect_timeout", (int) properties.getHttp().getConnectTimeout().toMillis());
        request.put("adapay_socket_timeout", (int) properties.getHttp().getReadTimeout().toMillis());
        request.put("adapay_connection_request_timeout", (int) properties.getHttp().getReadTimeout().toMillis());
        try {
            Map<String, Object> response = AdapayTools.downloadBill(request, credentials.configKey());
            String downloadUrl = firstStringByKey(response, BILL_URL_KEYS);
            if (isBlank(downloadUrl)) {
                downloadUrl = firstUrl(response);
            }
            if (isBlank(downloadUrl)) {
                throw new IllegalStateException("AdaPay bill download API returned no bill_download_url.");
            }
            return downloadUrl;
        } catch (BaseAdaPayException ex) {
            throw new IllegalStateException("AdaPay SDK bill download URL query failed.", ex);
        }
    }

    private void initializeSdk(PaymentGatewayCredentialResolver.AdapayCredentials credentials) {
        String configKey = credentials.configKey();
        if (initializedConfigKeys.contains(configKey)) {
            return;
        }
        synchronized (sdkInitializationMonitor) {
            if (initializedConfigKeys.contains(configKey)) {
                return;
            }
            PaymentGatewayProperties.AdapaySdk adapay = properties.getAdapaySdk();
            MerConfig config = new MerConfig();
            config.setApiKey(credentials.apiKey());
            config.setRSAPrivateKey(credentials.rsaPrivateKey());
            if (!isBlank(credentials.rsaPublicKey())) {
                config.setRSAPublicKey(credentials.rsaPublicKey());
            }
            Adapay.debug = adapay.isDebug();
            // 账单回填必须打到真实开放平台，避免测试开关误入生产回填任务。
            Adapay.prodMode = true;
            try {
                // AdaPay SDK stores merchant configs globally; publish initialized state only after registration completes.
                Adapay.addMerConfig(config, configKey);
                initializedConfigKeys.add(configKey);
            } catch (Exception ex) {
                throw new IllegalStateException("AdaPay SDK merchant config initialization failed.", ex);
            }
        }
    }

    private PaymentBillFile failAfterRetries(RuntimeException ex) {
        throw new IllegalStateException("AdaPay SDK bill pull failed after retries.", ex);
    }

    private static String firstStringByKey(Object value, Set<String> normalizedKeys) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() instanceof String key
                        && normalizedKeys.contains(normalizeKey(key))
                        && entry.getValue() instanceof String text
                        && !isBlank(text)) {
                    return text;
                }
                String found = firstStringByKey(entry.getValue(), normalizedKeys);
                if (!isBlank(found)) {
                    return found;
                }
            }
        }
        if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                String found = firstStringByKey(item, normalizedKeys);
                if (!isBlank(found)) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String firstUrl(Object value) {
        if (value instanceof Map<?, ?> map) {
            for (Object entryValue : map.values()) {
                String found = firstUrl(entryValue);
                if (!isBlank(found)) {
                    return found;
                }
            }
        }
        if (value instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                String found = firstUrl(item);
                if (!isBlank(found)) {
                    return found;
                }
            }
        }
        if (value instanceof String text && (text.startsWith("http://") || text.startsWith("https://"))) {
            return text;
        }
        return null;
    }

    private static String normalizeKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        StringBuilder builder = new StringBuilder(lower.length());
        for (int index = 0; index < lower.length(); index++) {
            char ch = lower.charAt(index);
            if (Character.isLetterOrDigit(ch)) {
                builder.append(ch);
            }
        }
        return builder.toString();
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
}

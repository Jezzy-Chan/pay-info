package com.payinfo.sync.infrastructure.adapter.payment.alipay;

import com.alipay.api.AlipayApiException;
import com.alipay.api.AlipayClient;
import com.alipay.api.AlipayConfig;
import com.alipay.api.DefaultAlipayClient;
import com.alipay.api.domain.AlipayDataDataserviceBillDownloadurlQueryModel;
import com.alipay.api.request.AlipayDataDataserviceBillDownloadurlQueryRequest;
import com.alipay.api.response.AlipayDataDataserviceBillDownloadurlQueryResponse;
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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AlipayPaymentBillFileAdapter implements PaymentBillFilePullPort {

    private static final DateTimeFormatter BILL_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private final PaymentGatewayProperties properties;
    private final PaymentGatewayCredentialResolver credentialResolver;
    private final RetryExecutor retryExecutor;
    private final OfficialSdkBillFileFetcher billFileFetcher;
    private final Map<String, AlipayClient> alipayClients = new ConcurrentHashMap<>();

    public AlipayPaymentBillFileAdapter(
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
     * Returns whether this adapter handles Alipay.
     *
     * @param channel normalized payment channel
     * @return true for Alipay
     */
    @Override
    public boolean supports(PaymentChannel channel) {
        return channel == PaymentChannel.ALIPAY;
    }

    /**
     * Pulls one Alipay T+1 trade bill through the official Alipay SDK.
     *
     * @param command tenant-scoped bill pull command
     * @return streaming bill file
     */
    @Override
    public PaymentBillFile pull(PullPaymentBillCommand command) {
        PaymentGatewayCredentialResolver.AlipayCredentials credentials =
                credentialResolver.requireAlipay(command.sourceAccount(), properties.getAlipaySdk());
        return retryExecutor.execute(
                "alipay.sdk.pull-t1-bill-file",
                properties.getHttp().getMaxAttempts(),
                properties.getHttp().getRetryBackoff(),
                ex -> true,
                () -> pullBySdk(command, credentials),
                this::failAfterRetries
        );
    }

    private PaymentBillFile pullBySdk(
            PullPaymentBillCommand command,
            PaymentGatewayCredentialResolver.AlipayCredentials credentials
    ) {
        String downloadUrl = queryDownloadUrl(alipayClient(credentials), command);
        InputStream inputStream = billFileFetcher.fetchAlipay(downloadUrl);
        return PaymentBillFile.of(inputStream, () -> {
        });
    }

    private String queryDownloadUrl(AlipayClient client, PullPaymentBillCommand command) {
        PaymentGatewayProperties.AlipaySdk alipay = properties.getAlipaySdk();
        AlipayDataDataserviceBillDownloadurlQueryModel model = new AlipayDataDataserviceBillDownloadurlQueryModel();
        model.setBillType(requiredText(alipay.getBillType(), "Alipay bill type"));
        model.setBillDate(BILL_DATE.format(command.tradeDate()));
        if (!isBlank(alipay.getSecure())) {
            model.setSecure(alipay.getSecure());
        }
        AlipayDataDataserviceBillDownloadurlQueryRequest request = new AlipayDataDataserviceBillDownloadurlQueryRequest();
        request.setBizModel(model);
        try {
            AlipayDataDataserviceBillDownloadurlQueryResponse response = client.execute(request);
            if (response == null || !response.isSuccess() || isBlank(response.getBillDownloadUrl())) {
                String message = response == null ? "empty response" : response.getSubMsg();
                throw new IllegalStateException("Alipay bill download URL query failed: " + message);
            }
            return response.getBillDownloadUrl();
        } catch (AlipayApiException ex) {
            throw new IllegalStateException("Alipay SDK bill URL query failed.", ex);
        }
    }

    private AlipayClient alipayClient(PaymentGatewayCredentialResolver.AlipayCredentials credentials) {
        // SDK client embeds signer material; cache by account so one tenant never reuses another signer.
        return alipayClients.computeIfAbsent(credentials.appId(), ignored -> createClient(credentials));
    }

    private AlipayClient createClient(PaymentGatewayCredentialResolver.AlipayCredentials credentials) {
        PaymentGatewayProperties.AlipaySdk alipay = properties.getAlipaySdk();
        AlipayConfig config = new AlipayConfig();
        config.setServerUrl(alipay.getServerUrl());
        config.setAppId(credentials.appId());
        config.setPrivateKey(credentials.merchantPrivateKey());
        config.setAlipayPublicKey(credentials.alipayPublicKey());
        config.setFormat(requiredText(alipay.getFormat(), "Alipay SDK response format").toLowerCase(Locale.ROOT));
        config.setCharset(requiredText(alipay.getCharset(), "Alipay SDK charset"));
        config.setSignType(requiredText(alipay.getSignType(), "Alipay SDK sign type").toUpperCase(Locale.ROOT));
        config.setConnectTimeout((int) properties.getHttp().getConnectTimeout().toMillis());
        config.setReadTimeout((int) properties.getHttp().getReadTimeout().toMillis());
        try {
            return new DefaultAlipayClient(config);
        } catch (AlipayApiException ex) {
            throw new IllegalStateException("Alipay SDK client initialization failed.", ex);
        }
    }

    private PaymentBillFile failAfterRetries(RuntimeException ex) {
        throw new IllegalStateException("Alipay SDK bill pull failed after retries.", ex);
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

package com.payinfo.sync.infrastructure.adapter.payment.bill;

import com.payinfo.sync.domain.model.payment.PaymentChannel;

import java.nio.charset.Charset;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public record BillParseProfile(
        PaymentChannel channel,
        Charset charset,
        ZoneId zoneId,
        String source,
        String defaultCurrencyCode,
        List<String> payerColumns,
        List<String> orderNoColumns,
        List<String> transactionNoColumns,
        List<String> amountColumns,
        List<String> paidAtColumns,
        List<String> currencyColumns,
        List<String> statusColumns,
        List<String> remarkColumns,
        List<String> successStatusValues
) {

    private static final List<String> DEFAULT_PAYER_COLUMNS = List.of(
            "\u652f\u4ed8\u5ba2\u6237", "\u4ed8\u6b3e\u7528\u6237", "\u7528\u6237\u6807\u8bc6",
            "\u4e70\u5bb6\u652f\u4ed8\u5b9d\u8d26\u53f7", "\u4e70\u5bb6\u8d26\u53f7",
            "\u4ed8\u6b3e\u65b9", "\u4ed8\u6b3e\u4eba",
            "openid", "payer_openid", "buyer_logon_id", "buyer_user_id"
    );
    private static final List<String> DEFAULT_ORDER_NO_COLUMNS = List.of(
            "\u5546\u6237\u8ba2\u5355\u53f7", "\u8ba2\u5355\u53f7", "\u5546\u6237\u8bf7\u6c42\u6d41\u6c34\u53f7",
            "\u5546\u6237\u6d41\u6c34\u53f7", "\u5546\u6237\u5355\u53f7",
            "out_trade_no", "out_ord_id", "req_seq_id", "merchant_order_no", "order_no"
    );
    private static final List<String> DEFAULT_REMARK_COLUMNS = List.of(
            "\u5907\u6ce8", "\u5546\u54c1\u540d\u79f0", "\u5546\u6237\u6570\u636e\u5305",
            "\u5546\u54c1\u8bf4\u660e", "\u4e1a\u52a1\u5907\u6ce8",
            "body", "attach", "remark", "memo"
    );
    private static final List<String> COMMON_TRANSACTION_NO_COLUMNS = List.of(
            "\u5fae\u4fe1\u652f\u4ed8\u8ba2\u5355\u53f7", "\u652f\u4ed8\u5b9d\u4ea4\u6613\u53f7",
            "\u6c47\u4ed8\u5168\u5c40\u6d41\u6c34\u53f7", "\u5168\u5c40\u6d41\u6c34\u53f7",
            "\u4ea4\u6613\u6d41\u6c34\u53f7", "\u652f\u4ed8\u8ba2\u5355\u53f7",
            "\u4ea4\u6613\u53f7", "\u5e73\u53f0\u6d41\u6c34\u53f7",
            "transaction_id", "trade_no", "hf_seq_id", "gateway_trade_no"
    );
    private static final List<String> COMMON_AMOUNT_COLUMNS = List.of(
            "\u8ba2\u5355\u91d1\u989d", "\u8ba2\u5355\u91d1\u989d\uff08\u5143\uff09",
            "\u5e94\u7ed3\u8ba2\u5355\u91d1\u989d", "\u603b\u91d1\u989d",
            "\u5546\u5bb6\u5b9e\u6536", "\u5546\u5bb6\u5b9e\u6536\uff08\u5143\uff09",
            "\u4ea4\u6613\u91d1\u989d", "\u652f\u4ed8\u91d1\u989d", "\u5b9e\u9645\u652f\u4ed8\u91d1\u989d",
            "\u6536\u5165\uff08\u5143\uff09",
            "total_fee", "cash_fee", "receipt_amount", "trans_amt", "ord_amt", "amount"
    );
    private static final List<String> COMMON_PAID_AT_COLUMNS = List.of(
            "\u652f\u4ed8\u5b8c\u6210\u65f6\u95f4", "\u4ea4\u6613\u4ed8\u6b3e\u65f6\u95f4",
            "\u4ed8\u6b3e\u65f6\u95f4", "\u4ea4\u6613\u65f6\u95f4", "\u5b8c\u6210\u65f6\u95f4",
            "\u5165\u8d26\u65f6\u95f4",
            "success_time", "transaction_time", "gmt_payment", "pay_time", "end_time", "trans_time", "paid_at"
    );
    private static final List<String> COMMON_CURRENCY_COLUMNS = List.of(
            "\u5e01\u79cd", "currency", "currency_code", "fee_type"
    );
    private static final List<String> COMMON_STATUS_COLUMNS = List.of(
            "\u4ea4\u6613\u72b6\u6001", "\u652f\u4ed8\u72b6\u6001", "\u72b6\u6001",
            "trade_state", "trade_status", "trans_stat", "payment_status"
    );
    private static final List<String> COMMON_SUCCESS_STATUS_VALUES = List.of(
            "SUCCESS", "TRADE_SUCCESS", "S",
            "\u6210\u529f", "\u652f\u4ed8\u6210\u529f", "\u4ea4\u6613\u6210\u529f"
    );

    /**
     * Creates a parsing profile for bill files.
     *
     * @param channel normalized payment channel
     * @param charset bill file charset
     * @param zoneId local timezone used by platform bill timestamps
     * @param source platform source label
     * @param defaultCurrencyCode fallback currency code
     * @param payerColumns candidate payer/customer columns
     * @param orderNoColumns candidate merchant order number columns
     * @param transactionNoColumns candidate platform transaction number columns
     * @param amountColumns candidate payment amount columns
     * @param paidAtColumns candidate payment time columns
     * @param currencyColumns candidate currency columns
     * @param statusColumns candidate payment status columns
     * @param remarkColumns candidate remark columns
     * @param successStatusValues accepted success status tokens
     * @return parsing profile
     */
    public static BillParseProfile of(
            PaymentChannel channel,
            Charset charset,
            ZoneId zoneId,
            String source,
            String defaultCurrencyCode,
            List<String> payerColumns,
            List<String> orderNoColumns,
            List<String> transactionNoColumns,
            List<String> amountColumns,
            List<String> paidAtColumns,
            List<String> currencyColumns,
            List<String> statusColumns,
            List<String> remarkColumns,
            List<String> successStatusValues
    ) {
        return new BillParseProfile(
                channel,
                charset,
                zoneId,
                source,
                defaultCurrencyCode,
                merge(payerColumns, DEFAULT_PAYER_COLUMNS),
                merge(orderNoColumns, DEFAULT_ORDER_NO_COLUMNS),
                merge(transactionNoColumns, COMMON_TRANSACTION_NO_COLUMNS),
                merge(amountColumns, COMMON_AMOUNT_COLUMNS),
                merge(paidAtColumns, COMMON_PAID_AT_COLUMNS),
                merge(currencyColumns, COMMON_CURRENCY_COLUMNS),
                merge(statusColumns, COMMON_STATUS_COLUMNS),
                merge(remarkColumns, DEFAULT_REMARK_COLUMNS),
                merge(successStatusValues, COMMON_SUCCESS_STATUS_VALUES)
        );
    }

    /**
     * Creates a compact parsing profile and enriches it with common payment bill columns.
     *
     * @param channel normalized payment channel
     * @param charset bill file charset
     * @param zoneId local timezone used by platform bill timestamps
     * @param source platform source label
     * @param defaultCurrencyCode fallback currency code
     * @param transactionNoColumns candidate platform transaction number columns
     * @param amountColumns candidate payment amount columns
     * @param paidAtColumns candidate payment time columns
     * @param currencyColumns candidate currency columns
     * @param statusColumns candidate payment status columns
     * @param successStatusValues accepted success status tokens
     * @return parsing profile
     */
    public static BillParseProfile of(
            PaymentChannel channel,
            Charset charset,
            ZoneId zoneId,
            String source,
            String defaultCurrencyCode,
            List<String> transactionNoColumns,
            List<String> amountColumns,
            List<String> paidAtColumns,
            List<String> currencyColumns,
            List<String> statusColumns,
            List<String> successStatusValues
    ) {
        return of(
                channel,
                charset,
                zoneId,
                source,
                defaultCurrencyCode,
                DEFAULT_PAYER_COLUMNS,
                DEFAULT_ORDER_NO_COLUMNS,
                transactionNoColumns,
                amountColumns,
                paidAtColumns,
                currencyColumns,
                statusColumns,
                DEFAULT_REMARK_COLUMNS,
                successStatusValues
        );
    }

    private static List<String> merge(List<String> preferred, List<String> fallback) {
        Set<String> merged = new LinkedHashSet<>();
        addAll(merged, preferred);
        addAll(merged, fallback);
        return List.copyOf(merged);
    }

    private static void addAll(Set<String> target, List<String> values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                target.add(value);
            }
        }
    }
}

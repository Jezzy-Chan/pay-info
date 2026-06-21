package com.payinfo.sync.application.message;

import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.SourceAccount;
import com.payinfo.sync.domain.model.tenant.TenantId;

import java.time.LocalDate;
import java.util.Objects;

public record PaymentBillProcessMessage(
        String tenantId,
        String sourceAccount,
        LocalDate tradeDate,
        PaymentChannel channel,
        String gatewayTradeNo,
        int attempt
) {

    public PaymentBillProcessMessage {
        tenantId = TenantId.normalizeValue(tenantId);
        sourceAccount = SourceAccount.normalizeValue(sourceAccount);
        tradeDate = Objects.requireNonNull(tradeDate, "tradeDate");
        channel = Objects.requireNonNull(channel, "channel");
        if (gatewayTradeNo == null || gatewayTradeNo.isBlank()) {
            throw new IllegalArgumentException("gatewayTradeNo must not be blank.");
        }
        gatewayTradeNo = gatewayTradeNo.trim();
        if (attempt < 0) {
            attempt = 0;
        }
    }

    public PaymentBillProcessMessage(
            String tenantId,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo,
            int attempt
    ) {
        this(tenantId, SourceAccount.DEFAULT_VALUE, tradeDate, channel, gatewayTradeNo, attempt);
    }

    public PaymentBillProcessMessage(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            String channel,
            String gatewayTradeNo,
            int attempt
    ) {
        this(tenantId, sourceAccount, tradeDate, PaymentChannel.valueOf(channel.trim()), gatewayTradeNo, attempt);
    }

    /**
     * Creates a process message from a persisted bill identity.
     *
     * @param bill payment bill aggregate
     * @return message for asynchronous processors
     */
    public static PaymentBillProcessMessage from(PaymentBill bill) {
        return new PaymentBillProcessMessage(
                bill.tenantId(),
                bill.sourceAccount(),
                bill.tradeDate(),
                bill.channel(),
                bill.gatewayTradeNo(),
                0
        );
    }

    /**
     * Returns a retry message with incremented attempt count.
     *
     * @return retry message
     */
    public PaymentBillProcessMessage nextAttempt() {
        return new PaymentBillProcessMessage(tenantId, sourceAccount, tradeDate, channel, gatewayTradeNo, attempt + 1);
    }
}

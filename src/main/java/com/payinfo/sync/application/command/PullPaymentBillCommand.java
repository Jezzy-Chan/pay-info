package com.payinfo.sync.application.command;

import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.SourceAccount;
import com.payinfo.sync.domain.model.tenant.TenantId;

import java.time.LocalDate;
import java.util.Objects;

public record PullPaymentBillCommand(
        String tenantId,
        PaymentChannel channel,
        LocalDate tradeDate,
        String sourceAccount
) {

    public PullPaymentBillCommand {
        tenantId = TenantId.normalizeValue(tenantId);
        channel = Objects.requireNonNull(channel, "channel");
        tradeDate = Objects.requireNonNull(tradeDate, "tradeDate");
        sourceAccount = SourceAccount.normalizeValue(sourceAccount);
    }

    /**
     * Pulls a bill for the default payment account.
     *
     * @param tenantId SaaS tenant id
     * @param channel payment channel
     * @param tradeDate platform trade date
     */
    public PullPaymentBillCommand(String tenantId, PaymentChannel channel, LocalDate tradeDate) {
        this(tenantId, channel, tradeDate, "default");
    }

}

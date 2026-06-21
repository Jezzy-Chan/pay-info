package com.payinfo.sync.application.command;

import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.SourceAccount;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public record PaymentBillPullTarget(
        String sourceAccount,
        PaymentChannel channel
) {

    public PaymentBillPullTarget {
        sourceAccount = SourceAccount.normalizeValue(sourceAccount);
        channel = Objects.requireNonNull(channel, "channel");
    }

    /**
     * Builds a tenant-scoped pull command for one trade date.
     *
     * @param tenantId SaaS tenant id
     * @param tradeDate gateway trade date
     * @return pull command
     */
    public PullPaymentBillCommand toCommand(String tenantId, LocalDate tradeDate) {
        return new PullPaymentBillCommand(tenantId, channel, tradeDate, sourceAccount);
    }

    /**
     * Parses comma-separated account/channel targets such as default:ALIPAY,second:WECHAT_PAY.
     *
     * @param plan comma-separated pull target plan
     * @return immutable pull target list
     */
    public static List<PaymentBillPullTarget> parsePlan(String plan) {
        if (plan == null || plan.isBlank()) {
            return List.of();
        }
        return parsePlan(List.of(plan.split(",")));
    }

    /**
     * Parses account/channel targets from configuration entries.
     *
     * @param entries pull target entries
     * @return immutable pull target list
     */
    public static List<PaymentBillPullTarget> parsePlan(List<String> entries) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<PaymentBillPullTarget> targets = new ArrayList<>(entries.size());
        for (String entry : entries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            targets.add(parse(entry));
        }
        return List.copyOf(targets);
    }

    /**
     * Creates default-account targets for legacy channel-only schedules.
     *
     * @param channels payment channels
     * @return immutable pull target list
     */
    public static List<PaymentBillPullTarget> defaultAccountTargets(List<PaymentChannel> channels) {
        if (channels == null || channels.isEmpty()) {
            return List.of();
        }
        List<PaymentBillPullTarget> targets = new ArrayList<>(channels.size());
        for (PaymentChannel channel : channels) {
            if (channel != null) {
                targets.add(new PaymentBillPullTarget(SourceAccount.DEFAULT_VALUE, channel));
            }
        }
        return List.copyOf(targets);
    }

    private static PaymentBillPullTarget parse(String entry) {
        String normalizedEntry = entry.trim();
        String[] parts = normalizedEntry.split(":", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException("Invalid payment bill pull target: " + normalizedEntry);
        }
        return new PaymentBillPullTarget(
                parts[0].trim(),
                PaymentChannel.valueOf(parts[1].trim().toUpperCase(Locale.ROOT))
        );
    }
}

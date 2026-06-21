package com.payinfo.sync.domain.model.bill;

import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.RawPayload;
import com.payinfo.sync.domain.model.payment.SourceAccount;
import com.payinfo.sync.domain.model.tenant.TenantId;
import com.payinfo.sync.domain.shared.DomainInvariantViolationException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

public final class PaymentBill {

    private static final int MAX_BILL_NO_LENGTH = 128;
    private static final int MAX_PAYER_LENGTH = 128;
    private static final int MAX_REMARK_LENGTH = 512;

    private final UUID id;
    private final String tenantId;
    private final String sourceAccount;
    private final LocalDate tradeDate;
    private final PaymentChannel channel;
    private final String gatewayTradeNo;
    private final String merchantOrderNo;
    private final String payer;
    private final Instant paidAt;
    private final BigDecimal paidAmount;
    private final String currencyCode;
    private final String remark;
    private final RawPayload rawPayload;
    private final Instant createdAt;
    private PaymentBillStatus status;
    private Instant updatedAt;
    private long version;

    private PaymentBill(
            UUID id,
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo,
            String merchantOrderNo,
            String payer,
            Instant paidAt,
            BigDecimal paidAmount,
            String currencyCode,
            PaymentBillStatus status,
            String remark,
            RawPayload rawPayload,
            Instant createdAt,
            Instant updatedAt,
            long version
    ) {
        this.id = Objects.requireNonNull(id, "id");
        this.tenantId = TenantId.normalizeValue(tenantId);
        this.sourceAccount = SourceAccount.normalizeValue(sourceAccount);
        this.tradeDate = Objects.requireNonNull(tradeDate, "tradeDate");
        this.channel = Objects.requireNonNull(channel, "channel");
        this.gatewayTradeNo = requiredText(gatewayTradeNo, MAX_BILL_NO_LENGTH, "gatewayTradeNo");
        this.merchantOrderNo = optionalText(merchantOrderNo, MAX_BILL_NO_LENGTH, "merchantOrderNo");
        this.payer = optionalText(payer, MAX_PAYER_LENGTH, "payer");
        this.paidAt = Objects.requireNonNull(paidAt, "paidAt");
        this.paidAmount = normalizeAmount(paidAmount);
        this.currencyCode = normalizeCurrency(currencyCode);
        this.status = Objects.requireNonNull(status, "status");
        this.remark = optionalText(remark, MAX_REMARK_LENGTH, "remark");
        this.rawPayload = Objects.requireNonNull(rawPayload, "rawPayload");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) {
            throw new DomainInvariantViolationException("PaymentBill.updatedAt must not be before createdAt.");
        }
        if (version < 0) {
            throw new DomainInvariantViolationException("PaymentBill.version must not be negative.");
        }
        this.version = version;
    }

    /**
     * Creates a neutral bill aggregate after ACL parsing shields platform-specific fields.
     *
     * @param tenantId SaaS tenant id
     * @param sourceAccount payment account alias used to resolve credentials and audit bill origin
     * @param tradeDate local gateway trade date used as partition key
     * @param channel normalized payment channel
     * @param gatewayTradeNo gateway transaction number
     * @param merchantOrderNo merchant order number
     * @param payer payer/customer identifier
     * @param paidAt payment completion time
     * @param paidAmount payment amount
     * @param currencyCode ISO-4217 currency
     * @param remark bounded remark
     * @param rawPayload original bill row payload
     * @param clock trusted clock
     * @return initial payment bill aggregate
     */
    public static PaymentBill init(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo,
            String merchantOrderNo,
            String payer,
            Instant paidAt,
            BigDecimal paidAmount,
            String currencyCode,
            String remark,
            RawPayload rawPayload,
            Clock clock
    ) {
        Instant now = Instant.now(Objects.requireNonNull(clock, "clock"));
        return new PaymentBill(
                UUID.randomUUID(),
                tenantId,
                sourceAccount,
                tradeDate,
                channel,
                gatewayTradeNo,
                merchantOrderNo,
                payer,
                paidAt,
                paidAmount,
                currencyCode,
                PaymentBillStatus.INIT,
                remark,
                rawPayload,
                now,
                now,
                0
        );
    }

    /**
     * Creates a neutral bill aggregate for the default payment account.
     *
     * @param tenantId SaaS tenant id
     * @param tradeDate local gateway trade date used as partition key
     * @param channel normalized payment channel
     * @param gatewayTradeNo gateway transaction number
     * @param merchantOrderNo merchant order number
     * @param payer payer/customer identifier
     * @param paidAt payment completion time
     * @param paidAmount payment amount
     * @param currencyCode ISO-4217 currency
     * @param remark bounded remark
     * @param rawPayload original bill row payload
     * @param clock trusted clock
     * @return initial payment bill aggregate
     */
    public static PaymentBill init(
            String tenantId,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo,
            String merchantOrderNo,
            String payer,
            Instant paidAt,
            BigDecimal paidAmount,
            String currencyCode,
            String remark,
            RawPayload rawPayload,
            Clock clock
    ) {
        return init(tenantId, "default", tradeDate, channel, gatewayTradeNo, merchantOrderNo, payer,
                paidAt, paidAmount, currencyCode, remark, rawPayload, clock);
    }

    /**
     * Rehydrates trusted database state without exposing setters.
     *
     * @return rebuilt aggregate
     */
    public static PaymentBill rehydrate(
            UUID id,
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo,
            String merchantOrderNo,
            String payer,
            Instant paidAt,
            BigDecimal paidAmount,
            String currencyCode,
            PaymentBillStatus status,
            String remark,
            RawPayload rawPayload,
            Instant createdAt,
            Instant updatedAt,
            long version
    ) {
        return new PaymentBill(id, tenantId, sourceAccount, tradeDate, channel, gatewayTradeNo, merchantOrderNo, payer,
                paidAt, paidAmount, currencyCode, status, remark, rawPayload, createdAt, updatedAt, version);
    }

    /**
     * Rehydrates legacy trusted state that predates explicit source-account storage.
     *
     * @return rebuilt aggregate
     */
    public static PaymentBill rehydrate(
            UUID id,
            String tenantId,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo,
            String merchantOrderNo,
            String payer,
            Instant paidAt,
            BigDecimal paidAmount,
            String currencyCode,
            PaymentBillStatus status,
            String remark,
            RawPayload rawPayload,
            Instant createdAt,
            Instant updatedAt,
            long version
    ) {
        return rehydrate(id, tenantId, "default", tradeDate, channel, gatewayTradeNo, merchantOrderNo, payer,
                paidAt, paidAmount, currencyCode, status, remark, rawPayload, createdAt, updatedAt, version);
    }

    /**
     * Marks this bill as processed with one-way state transition.
     *
     * @param expectedVersion version read by the consumer before business processing
     * @param clock trusted clock
     */
    public void markProcessed(long expectedVersion, Clock clock) {
        transition(PaymentBillStatus.PROCESSED, expectedVersion, clock);
    }

    /**
     * Marks this bill as ignored with one-way state transition.
     *
     * @param expectedVersion version read by the consumer before business processing
     * @param clock trusted clock
     */
    public void markIgnored(long expectedVersion, Clock clock) {
        transition(PaymentBillStatus.IGNORED, expectedVersion, clock);
    }

    private void transition(PaymentBillStatus targetStatus, long expectedVersion, Clock clock) {
        Objects.requireNonNull(targetStatus, "targetStatus");
        if (version != expectedVersion) {
            throw new DomainInvariantViolationException("PaymentBill version was changed concurrently.");
        }
        if (status != PaymentBillStatus.INIT) {
            throw new DomainInvariantViolationException("PaymentBill state transition must start from INIT.");
        }
        status = targetStatus;
        updatedAt = Instant.now(Objects.requireNonNull(clock, "clock"));
        version++;
    }

    public UUID id() {
        return id;
    }

    public String tenantId() {
        return tenantId;
    }

    public String sourceAccount() {
        return sourceAccount;
    }

    public LocalDate tradeDate() {
        return tradeDate;
    }

    public PaymentChannel channel() {
        return channel;
    }

    public String gatewayTradeNo() {
        return gatewayTradeNo;
    }

    public String merchantOrderNo() {
        return merchantOrderNo;
    }

    public String payer() {
        return payer;
    }

    public Instant paidAt() {
        return paidAt;
    }

    public BigDecimal paidAmount() {
        return paidAmount;
    }

    public String currencyCode() {
        return currencyCode;
    }

    public PaymentBillStatus status() {
        return status;
    }

    public String remark() {
        return remark;
    }

    public RawPayload rawPayload() {
        return rawPayload;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }

    private static BigDecimal normalizeAmount(BigDecimal paidAmount) {
        Objects.requireNonNull(paidAmount, "paidAmount");
        if (paidAmount.signum() <= 0) {
            throw new DomainInvariantViolationException("PaymentBill.paidAmount must be positive.");
        }
        return paidAmount.setScale(4, RoundingMode.UNNECESSARY);
    }

    private static String normalizeCurrency(String currencyCode) {
        String normalized = requiredText(currencyCode, 3, "currencyCode").toUpperCase(Locale.ROOT);
        Currency.getInstance(normalized);
        return normalized;
    }

    private static String requiredText(String value, int maxLength, String fieldName) {
        String normalized = optionalText(value, maxLength, fieldName);
        if (normalized == null) {
            throw new DomainInvariantViolationException("PaymentBill." + fieldName + " must not be blank.");
        }
        return normalized;
    }

    private static String optionalText(String value, int maxLength, String fieldName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new DomainInvariantViolationException("PaymentBill." + fieldName + " exceeds max length.");
        }
        return normalized;
    }
}

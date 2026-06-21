package com.payinfo.sync.application.port.outbound;

import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.payment.PaymentChannel;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PaymentBillRepositoryPort {

    /**
     * Saves a bounded batch by the business idempotency identity.
     *
     * @param bills parsed payment bill aggregates
     * @return inserted row count, excluding duplicate identities
     */
    int saveAllIdempotently(List<PaymentBill> bills);

    /**
     * Loads one aggregate by the business idempotency identity.
     *
     * @param tenantId tenant id
     * @param sourceAccount payment account alias
     * @param tradeDate trade date partition key
     * @param channel payment channel
     * @param gatewayTradeNo gateway transaction number
     * @return matching aggregate when visible
     */
    Optional<PaymentBill> findByIdentity(
            String tenantId,
            String sourceAccount,
            LocalDate tradeDate,
            PaymentChannel channel,
            String gatewayTradeNo
    );

    /**
     * Saves a terminal state transition only if the previously observed version still matches.
     *
     * @param bill aggregate after domain transition
     * @param expectedVersion version read before processing
     * @return true when exactly one row moved from INIT
     */
    boolean saveTerminalTransition(PaymentBill bill, long expectedVersion);

    /**
     * Ensures already-terminal aggregate state is visible to all persistence projections.
     *
     * @param bill aggregate already visible in a terminal state
     */
    default void ensureTerminalState(PaymentBill bill) {
    }
}

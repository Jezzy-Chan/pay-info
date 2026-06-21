package com.payinfo.sync.application.service;

import com.payinfo.sync.application.dto.PaymentBillProcessingResult;
import com.payinfo.sync.application.message.PaymentBillProcessMessage;
import com.payinfo.sync.application.port.outbound.PaymentBillRepositoryPort;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.bill.PaymentBillStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Objects;

@Service
public class PaymentBillProcessingService {

    private final PaymentBillRepositoryPort repository;
    private final Clock clock;

    public PaymentBillProcessingService(PaymentBillRepositoryPort repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Processes one bill message with strict read-check-write semantics.
     *
     * @param message tenant-scoped bill identity
     * @return processing decision used by the consumer acknowledgement path
     */
    @Transactional
    public PaymentBillProcessingResult process(PaymentBillProcessMessage message) {
        Objects.requireNonNull(message, "message");
        TenantContext.requireMatching(message.tenantId());

        PaymentBill bill = repository.findByIdentity(
                message.tenantId(),
                message.sourceAccount(),
                message.tradeDate(),
                message.channel(),
                message.gatewayTradeNo()
        ).orElseThrow(() -> new PaymentBillNotReadyException("Payment bill is not visible for processing yet."));

        if (bill.status() != PaymentBillStatus.INIT) {
            repository.ensureTerminalState(bill);
            return PaymentBillProcessingResult.idempotentAck();
        }

        long expectedVersion = bill.version();
        bill.markProcessed(expectedVersion, clock);
        boolean updated = repository.saveTerminalTransition(bill, expectedVersion);
        if (!updated) {
            // Do not spin in a worker thread; delayed retry messages protect hot bills from exhausting consumers.
            throw new PaymentBillOptimisticLockConflictException("Payment bill version changed during terminal transition.");
        }
        return PaymentBillProcessingResult.processed();
    }
}

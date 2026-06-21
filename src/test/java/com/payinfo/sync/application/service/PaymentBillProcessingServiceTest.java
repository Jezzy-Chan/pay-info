package com.payinfo.sync.application.service;

import com.payinfo.sync.application.dto.PaymentBillProcessingDecision;
import com.payinfo.sync.application.dto.PaymentBillProcessingResult;
import com.payinfo.sync.application.message.PaymentBillProcessMessage;
import com.payinfo.sync.application.port.outbound.PaymentBillRepositoryPort;
import com.payinfo.sync.application.tenant.TenantContext;
import com.payinfo.sync.domain.model.bill.PaymentBill;
import com.payinfo.sync.domain.model.bill.PaymentBillStatus;
import com.payinfo.sync.domain.model.payment.PaymentChannel;
import com.payinfo.sync.domain.model.payment.RawPayload;
import com.payinfo.sync.domain.model.tenant.TenantId;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentBillProcessingServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-06-13T00:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate TRADE_DATE = LocalDate.of(2026, 6, 12);

    @Test
    void processMovesInitBillWithExpectedVersionGuard() {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessingService service = new PaymentBillProcessingService(repository, CLOCK);
        PaymentBill bill = bill(PaymentBillStatus.INIT, 7);
        when(repository.findByIdentity("tenant-a", "wx-default", TRADE_DATE, PaymentChannel.WECHAT_PAY, "GTN-1"))
                .thenReturn(Optional.of(bill));
        when(repository.saveTerminalTransition(eq(bill), eq(7L)))
                .thenReturn(true);

        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            PaymentBillProcessingResult result = service.process(message());

            assertThat(result.decision()).isEqualTo(PaymentBillProcessingDecision.PROCESSED);
        }
        verify(repository).saveTerminalTransition(eq(bill), eq(7L));
    }

    @Test
    void processAcksNonInitBillWithoutOverwrite() {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessingService service = new PaymentBillProcessingService(repository, CLOCK);
        PaymentBill bill = bill(PaymentBillStatus.PROCESSED, 8);
        when(repository.findByIdentity("tenant-a", "wx-default", TRADE_DATE, PaymentChannel.WECHAT_PAY, "GTN-1"))
                .thenReturn(Optional.of(bill));

        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            PaymentBillProcessingResult result = service.process(message());

            assertThat(result.decision()).isEqualTo(PaymentBillProcessingDecision.IDEMPOTENT_ACK);
        }
        verify(repository, never()).saveTerminalTransition(any(), anyLong());
        verify(repository).ensureTerminalState(bill);
    }

    @Test
    void processThrowsConflictWhenCasLosesRace() {
        PaymentBillRepositoryPort repository = mock(PaymentBillRepositoryPort.class);
        PaymentBillProcessingService service = new PaymentBillProcessingService(repository, CLOCK);
        PaymentBill bill = bill(PaymentBillStatus.INIT, 3);
        when(repository.findByIdentity("tenant-a", "wx-default", TRADE_DATE, PaymentChannel.WECHAT_PAY, "GTN-1"))
                .thenReturn(Optional.of(bill));
        when(repository.saveTerminalTransition(eq(bill), eq(3L)))
                .thenReturn(false);

        try (TenantContext.Scope ignored = TenantContext.bind(TenantId.of("tenant-a"))) {
            assertThatThrownBy(() -> service.process(message()))
                    .isInstanceOf(PaymentBillOptimisticLockConflictException.class);
        }
    }

    private static PaymentBillProcessMessage message() {
        return new PaymentBillProcessMessage("tenant-a", "wx-default", TRADE_DATE, PaymentChannel.WECHAT_PAY, "GTN-1", 0);
    }

    private static PaymentBill bill(PaymentBillStatus status, long version) {
        return PaymentBill.rehydrate(
                UUID.randomUUID(),
                "tenant-a",
                "wx-default",
                TRADE_DATE,
                PaymentChannel.WECHAT_PAY,
                "GTN-1",
                "ORDER-1",
                "payer-1",
                Instant.parse("2026-06-12T10:11:12Z"),
                new BigDecimal("12.3400"),
                "CNY",
                status,
                "remark",
                RawPayload.fromJson("{\"source\":\"test\"}"),
                Instant.parse("2026-06-13T00:00:00Z"),
                Instant.parse("2026-06-13T00:00:00Z"),
                version
        );
    }
}

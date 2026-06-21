package com.payinfo.sync.application.command;

import com.payinfo.sync.domain.model.payment.PaymentChannel;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentBillPullTargetTest {

    @Test
    void parsePlanCreatesExplicitAccountChannelTargets() {
        List<PaymentBillPullTarget> targets = PaymentBillPullTarget.parsePlan(
                "default:ALIPAY,second:WECHAT_PAY,third:HUIFU"
        );

        assertThat(targets).containsExactly(
                new PaymentBillPullTarget("default", PaymentChannel.ALIPAY),
                new PaymentBillPullTarget("second", PaymentChannel.WECHAT_PAY),
                new PaymentBillPullTarget("third", PaymentChannel.HUIFU)
        );
    }

    @Test
    void defaultAccountTargetsPreserveLegacyChannelOnlyScheduling() {
        List<PaymentBillPullTarget> targets = PaymentBillPullTarget.defaultAccountTargets(
                List.of(PaymentChannel.ALIPAY, PaymentChannel.HUIFU)
        );

        assertThat(targets).containsExactly(
                new PaymentBillPullTarget("default", PaymentChannel.ALIPAY),
                new PaymentBillPullTarget("default", PaymentChannel.HUIFU)
        );
    }

    @Test
    void toCommandKeepsTenantBoundarySeparateFromSourceAccount() {
        PullPaymentBillCommand command = new PaymentBillPullTarget("second", PaymentChannel.WECHAT_PAY)
                .toCommand("tenant-a", LocalDate.of(2026, 6, 20));

        assertThat(command.tenantId()).isEqualTo("tenant-a");
        assertThat(command.sourceAccount()).isEqualTo("second");
        assertThat(command.channel()).isEqualTo(PaymentChannel.WECHAT_PAY);
    }

    @Test
    void parsePlanRejectsAmbiguousEntries() {
        assertThatThrownBy(() -> PaymentBillPullTarget.parsePlan("second"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid payment bill pull target");
    }
}

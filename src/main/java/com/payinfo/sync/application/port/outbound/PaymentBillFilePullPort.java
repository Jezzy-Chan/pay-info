package com.payinfo.sync.application.port.outbound;

import com.payinfo.sync.application.command.PullPaymentBillCommand;
import com.payinfo.sync.application.dto.PaymentBillFile;
import com.payinfo.sync.domain.model.payment.PaymentChannel;

public interface PaymentBillFilePullPort {

    /**
     * Returns whether this adapter owns the requested channel.
     *
     * @param channel normalized payment channel
     * @return true when supported
     */
    boolean supports(PaymentChannel channel);

    /**
     * Pulls one T+1 bill file through an official payment SDK.
     *
     * @param command tenant-scoped bill pull command
     * @return streaming bill file
     */
    PaymentBillFile pull(PullPaymentBillCommand command);
}

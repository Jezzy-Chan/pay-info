package com.payinfo.sync.application.dto;

public record PaymentBillProcessingResult(PaymentBillProcessingDecision decision) {

    /**
     * Returns a result for a bill moved out of INIT by the current consumer.
     *
     * @return processed result
     */
    public static PaymentBillProcessingResult processed() {
        return new PaymentBillProcessingResult(PaymentBillProcessingDecision.PROCESSED);
    }

    /**
     * Returns a result for a bill already consumed by a previous delivery attempt.
     *
     * @return idempotent acknowledgement result
     */
    public static PaymentBillProcessingResult idempotentAck() {
        return new PaymentBillProcessingResult(PaymentBillProcessingDecision.IDEMPOTENT_ACK);
    }
}

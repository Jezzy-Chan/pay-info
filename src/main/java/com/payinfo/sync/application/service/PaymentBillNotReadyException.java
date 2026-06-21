package com.payinfo.sync.application.service;

public class PaymentBillNotReadyException extends RuntimeException {

    public PaymentBillNotReadyException(String message) {
        super(message);
    }
}

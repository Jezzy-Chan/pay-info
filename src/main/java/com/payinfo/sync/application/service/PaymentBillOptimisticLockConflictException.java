package com.payinfo.sync.application.service;

public class PaymentBillOptimisticLockConflictException extends RuntimeException {

    public PaymentBillOptimisticLockConflictException(String message) {
        super(message);
    }
}

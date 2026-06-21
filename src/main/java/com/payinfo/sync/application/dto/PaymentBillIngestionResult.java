package com.payinfo.sync.application.dto;

public record PaymentBillIngestionResult(
        long parsedRows,
        long insertedRows,
        long ignoredRows,
        long invalidRows
) {

    public PaymentBillIngestionResult plus(PaymentBillIngestionResult other) {
        return new PaymentBillIngestionResult(
                parsedRows + other.parsedRows,
                insertedRows + other.insertedRows,
                ignoredRows + other.ignoredRows,
                invalidRows + other.invalidRows
        );
    }
}

package com.bank.management.ledger.cash;

public enum CashOperationStatus {
    PENDING_APPROVAL,
    COMPLETED,
    REJECTED,
    FAILED,
    /** Not approved or rejected within 24 h (DESIGN §8.3 four-eyes rule). No money moved. */
    EXPIRED
}

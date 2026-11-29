package com.bank.management.ledger.transfer;

/** DESIGN §8.1 {@code transfers.status}. 1.21 uses COMPLETED and FAILED; the rest come in 1.22. */
public enum TransferStatus {
    COMPLETED,
    ON_HOLD,
    REJECTED,
    FAILED,
    CANCELLED,
    EXPIRED
}

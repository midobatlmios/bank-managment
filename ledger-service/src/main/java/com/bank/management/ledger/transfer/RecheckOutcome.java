package com.bank.management.ledger.transfer;

/** What one fraud recheck did to a hold (task 5.9). The job counts them for its log line. */
public enum RecheckOutcome {
    /** ALLOW, and the money moved. */
    COMPLETED,
    /** ALLOW, but the money couldn't move (insufficient funds, frozen, limit): FAILED. */
    FAILED,
    /** REVIEW: still held, now for staff to decide. */
    IN_REVIEW,
    /** BLOCK: REJECTED. */
    REJECTED,
    /** The hold changed during the call (cancelled, expired, decided by a fraud event). */
    NOTHING_TO_DO
}

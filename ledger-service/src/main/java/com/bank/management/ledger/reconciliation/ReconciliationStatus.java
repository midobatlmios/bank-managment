package com.bank.management.ledger.reconciliation;

/** RUNNING while the checks run; then OK, MISMATCH (a check found a problem) or ERROR (the run itself crashed). */
public enum ReconciliationStatus {
    RUNNING,
    OK,
    MISMATCH,
    ERROR
}

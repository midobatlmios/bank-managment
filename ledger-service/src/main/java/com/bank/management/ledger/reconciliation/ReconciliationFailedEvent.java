package com.bank.management.ledger.reconciliation;

/** Payload of {@code reconciliation.failed} (DESIGN §9): the notification service alerts the admins. */
public record ReconciliationFailedEvent(long runId, int mismatchCount) {
}

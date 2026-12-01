package com.bank.management.ledger.reconciliation;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** One row of {@code reconciliation_runs}; {@code details} is the stored report, or the error. */
public record ReconciliationRunResponse(
        long id,
        Instant startedAt,
        Instant finishedAt,
        ReconciliationStatus status,
        JsonNode details) {
}

package com.bank.management.ledger.idempotency;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

public record IdempotencyRecord(
        String scope,
        String key,
        String requestHash,
        int responseStatus,
        JsonNode responseBody,
        Instant createdAt,
        Instant expiresAt) {
}

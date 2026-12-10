package com.bank.management.fraud.outcome;

import com.bank.management.common.core.event.EventEnvelope;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Copies how each transfer ended into {@code transfer_outcomes} (DESIGN §9), from the ledger's
 * {@code transfer.completed}, {@code transfer.failed} and {@code transfer.rejected} events. The
 * NEW_DESTINATION and REPEATED_FAILURES rules read this table.
 *
 * <p>Why a copy instead of asking the ledger: the pre-check has 300 ms and must work when the ledger is
 * busy. A local table, fed by events, answers in a millisecond. It can be a few seconds behind; for
 * "have you paid this person before?" that is fine.
 *
 * <p>Runs inside {@code IdempotentConsumer}'s transaction: a redelivered event is skipped there, so
 * this insert runs once per event. A second, different event for the same transfer would break the
 * unique key: that would be a ledger bug, so it fails, is retried 3 times and lands in
 * {@code fraud.events.dlq} for a person to look at, rather than being silently dropped.
 */
@Component
public class TransferOutcomeHandler {
    /** Routing key → the status stored. Also the bindings of {@code fraud.events}. */
    public static final Map<String, String> STATUS_BY_EVENT = Map.of(
            "transfer.completed", "COMPLETED",
            "transfer.failed", "FAILED",
            "transfer.rejected", "REJECTED");

    private final JdbcTemplate jdbcTemplate;

    public TransferOutcomeHandler(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void handle(EventEnvelope<JsonNode> event) {
        String status = STATUS_BY_EVENT.get(event.eventType());
        if (status == null) {
            throw new IllegalArgumentException("Not a transfer outcome: " + event.eventType());
        }
        JsonNode payload = Objects.requireNonNull(event.payload(), "payload");
        jdbcTemplate.update(
                """
                INSERT INTO transfer_outcomes (transfer_reference, from_account_id, to_account_id, amount, status,
                                               failure_code, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                text(payload, "transferRef"),
                number(payload, "fromAccountId").longValue(),
                number(payload, "toAccountId").longValue(),
                amount(payload),
                status,
                "FAILED".equals(status) ? text(payload, "code") : null,
                // When it happened at the ledger, not when we read it: "in the last hour" means the
                // real hour, even if RabbitMQ was down for a while.
                Timestamp.from(Objects.requireNonNull(event.occurredAt(), "occurredAt")));
    }

    /** A missing field is a broken event: fail, so it ends in the .dlq instead of a half-filled row. */
    private static JsonNode required(JsonNode payload, String field) {
        JsonNode node = payload.get(field);
        if (node == null || node.isNull()) {
            throw new IllegalArgumentException("Transfer event without " + field);
        }
        return node;
    }

    private static String text(JsonNode payload, String field) {
        return required(payload, field).asString();
    }

    private static JsonNode number(JsonNode payload, String field) {
        JsonNode node = required(payload, field);
        if (!node.isIntegralNumber()) {
            throw new IllegalArgumentException("Transfer event field " + field + " is not a whole number");
        }
        return node;
    }

    /** Read as BigDecimal (IdempotentConsumer keeps JSON decimals exact): 300.10 stays 300.10. */
    private static BigDecimal amount(JsonNode payload) {
        JsonNode node = required(payload, "amount");
        if (!node.isNumber()) {
            throw new IllegalArgumentException("Transfer event amount is not a number");
        }
        return node.decimalValue();
    }
}

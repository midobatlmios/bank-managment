package com.bank.management.fraud.outcome;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.fraud.check.FraudCheckRequest;
import com.bank.management.fraud.check.FraudCheckService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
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
 * <p><b>Asynchronous review</b> (task 5.10): a {@code transfer.completed} whose
 * {@code fraudDecision} is {@code UNCHECKED} went through without fraud's answer, so the rules judge
 * it now. That runs <i>before</i> the outcome is stored: stored first, this transfer would count as
 * "paid before" and NEW_DESTINATION could never fire on it.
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

    /** The ledger's {@code fraudDecision} for a transfer it completed without fraud's answer. */
    static final String UNCHECKED = "UNCHECKED";

    private final JdbcTemplate jdbcTemplate;
    private final FraudCheckService fraudCheckService;

    public TransferOutcomeHandler(JdbcTemplate jdbcTemplate, FraudCheckService fraudCheckService) {
        this.jdbcTemplate = jdbcTemplate;
        this.fraudCheckService = fraudCheckService;
    }

    public void handle(EventEnvelope<JsonNode> event) {
        String status = STATUS_BY_EVENT.get(event.eventType());
        if (status == null) {
            throw new IllegalArgumentException("Not a transfer outcome: " + event.eventType());
        }
        JsonNode payload = Objects.requireNonNull(event.payload(), "payload");
        Instant occurredAt = Objects.requireNonNull(event.occurredAt(), "occurredAt");
        if ("COMPLETED".equals(status) && isUnchecked(payload)) {
            fraudCheckService.review(new FraudCheckRequest(
                    text(payload, "transferRef"),
                    number(payload, "userId").longValue(),
                    number(payload, "fromAccountId").longValue(),
                    number(payload, "toAccountId").longValue(),
                    amount(payload)), occurredAt);
        }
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
                Timestamp.from(occurredAt));
    }

    /** Missing or null means no review: older events and the other decisions were judged already. */
    private static boolean isUnchecked(JsonNode payload) {
        JsonNode decision = payload.get("fraudDecision");
        return decision != null && decision.isString() && UNCHECKED.equals(decision.asString());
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

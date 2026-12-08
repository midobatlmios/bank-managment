package com.bank.management.ledger.outbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.outbox.OutboxService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
class OutboxServiceTest {
    @Autowired
    private OutboxService outboxService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void addsPendingEnvelopeToOutbox() {
        UUID eventId = UUID.randomUUID();
        EventEnvelope<Map<String, Object>> event = event(eventId);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        try {
            transaction.executeWithoutResult(status -> outboxService.add(event));

            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT * FROM outbox_events WHERE event_id = ?",
                    eventId.toString());
            assertEquals("transfer", row.get("aggregate_type"));
            assertEquals("123", row.get("aggregate_id"));
            assertEquals(2L, ((Number) row.get("aggregate_version")).longValue());
            assertEquals("transfer.completed", row.get("event_type"));
            assertEquals("transfer.completed", row.get("routing_key"));
            assertEquals("PENDING", row.get("status"));
            assertEquals(0, ((Number) row.get("attempts")).intValue());
            assertNotNull(row.get("next_attempt_at"));
            assertNotNull(row.get("created_at"));
            assertEquals(event.eventType(), objectMapper.readTree(row.get("payload").toString())
                    .get("eventType")
                    .asText());
        } finally {
            jdbcTemplate.update("DELETE FROM outbox_events WHERE event_id = ?", eventId.toString());
        }
    }

    @Test
    void outboxRowRollsBackWithBusinessTransaction() {
        UUID eventId = UUID.randomUUID();
        String businessTargetId = eventId.toString();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        try {
            assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
                jdbcTemplate.update(
                        """
                        INSERT INTO audit_log (action, target_type, target_id, created_at)
                        VALUES ('OUTBOX_ROLLBACK_TEST', 'TEST', ?, ?)
                        """,
                        businessTargetId,
                        Timestamp.from(Instant.now()));
                outboxService.add(event(eventId));
                throw new IllegalStateException("Simulated business failure");
            }));

            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM outbox_events WHERE event_id = ?",
                    Integer.class,
                    eventId.toString()));
            assertEquals(0, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_log WHERE target_id = ?",
                    Integer.class,
                    businessTargetId));
        } finally {
            jdbcTemplate.update("DELETE FROM outbox_events WHERE event_id = ?", eventId.toString());
            jdbcTemplate.update("DELETE FROM audit_log WHERE target_id = ?", businessTargetId);
        }
    }

    /** As a JSON column, MySQL gave back 1.234567890123457e16 and 100.1 (V8). */
    @Test
    void amountsAreStoredDigitForDigit() {
        UUID eventId = UUID.randomUUID();
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(
                eventId, "cash.completed", 1, Instant.now(), "ledger-service", "cash_operation:1", 1,
                Map.of("big", new BigDecimal("12345678901234567.89"), "small", new BigDecimal("100.10")));

        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> outboxService.add(event));

            assertEquals(objectMapper.writeValueAsString(event), jdbcTemplate.queryForObject(
                    "SELECT payload FROM outbox_events WHERE event_id = ?", String.class, eventId.toString()));
        } finally {
            jdbcTemplate.update("DELETE FROM outbox_events WHERE event_id = ?", eventId.toString());
        }
    }

    @Test
    void requiresAnExistingTransaction() {
        assertThrows(IllegalTransactionStateException.class, () -> outboxService.add(event(UUID.randomUUID())));
    }

    private EventEnvelope<Map<String, Object>> event(UUID eventId) {
        return new EventEnvelope<>(
                eventId,
                "transfer.completed",
                1,
                Instant.now(),
                "ledger-service",
                "transfer:123",
                2,
                Map.of("transferRef", "ref-123"));
    }
}

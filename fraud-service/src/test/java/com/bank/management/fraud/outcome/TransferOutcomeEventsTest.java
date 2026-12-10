package com.bank.management.fraud.outcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.fraud.config.FraudMessagingConfiguration;
import com.bank.management.fraud.rule.FraudRuleEngine;
import com.bank.management.fraud.rule.TransferCheck;
import com.bank.management.fraud.test.TestClock;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.4: the ledger's {@code transfer.*} events, sent through RabbitMQ like the ledger's outbox
 * sends them, end up in {@code transfer_outcomes}, once each, and the rules use them.
 *
 * <p>The clock is pinned to 14:00 Casablanca time (June 2026), so the night rule stays quiet, and
 * every event's {@code occurredAt} is set relative to it. Each test uses its own accounts.
 *
 * <p>Listeners don't start by themselves in tests. This class turns fraud's listener on in a context
 * of its own, and {@code @DirtiesContext} closes that context after the class, so it can't linger and
 * read fraud.events while other test classes run.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "banking.messaging.listeners.auto-startup=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TransferOutcomeEventsTest {
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final Instant NOW = Instant.parse("2026-06-15T13:00:00Z");
    private static final String DLQ = FraudMessagingConfiguration.QUEUE + BankingTopology.DEAD_LETTER_SUFFIX;
    private static final AtomicLong ACCOUNTS = new AtomicLong(50_000);

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FraudRuleEngine engine;

    @Autowired
    private TestClock clock;

    private long from;
    private long to;

    @BeforeEach
    void setUp() {
        // Other modules' tests publish transfer events in bank_test too: start from an empty queue.
        amqpAdmin.purgeQueue(FraudMessagingConfiguration.QUEUE, false);
        from = ACCOUNTS.incrementAndGet();
        to = ACCOUNTS.incrementAndGet();
        clock.pinAt(NOW);
    }

    // ---------------------------------------------------------------- storing the outcomes

    @Test
    void completedTransferIsStoredExactly() {
        String reference = reference();
        Instant occurredAt = NOW.minus(Duration.ofMinutes(3));

        publish("transfer.completed", reference, occurredAt, payload(reference, "300.10", null));

        Map<String, Object> row = awaitOutcome(reference);
        assertThat(row.get("status")).isEqualTo("COMPLETED");
        assertThat(((Number) row.get("from_account_id")).longValue()).isEqualTo(from);
        assertThat(((Number) row.get("to_account_id")).longValue()).isEqualTo(to);
        // Exact: 300.10, not 300.1 or 300.0999…
        assertThat((BigDecimal) row.get("amount")).isEqualByComparingTo("300.10");
        assertThat(row.get("failure_code")).isNull();
        // The ledger's time, not the moment we read the event.
        assertThat(jdbcTemplate.queryForObject(
                "SELECT occurred_at FROM transfer_outcomes WHERE transfer_reference = ?", Timestamp.class, reference)
                .toInstant()).isEqualTo(occurredAt);
    }

    @Test
    void failedAndRejectedAreStoredWithTheirStatus() {
        String failed = reference();
        String rejected = reference();

        publish("transfer.failed", failed, NOW, payload(failed, "50.00", "INSUFFICIENT_FUNDS"));
        publish("transfer.rejected", rejected, NOW, payload(rejected, "50.00", null));

        assertThat(awaitOutcome(failed)).containsEntry("status", "FAILED")
                .containsEntry("failure_code", "INSUFFICIENT_FUNDS");
        assertThat(awaitOutcome(rejected)).containsEntry("status", "REJECTED")
                .containsEntry("failure_code", null);
    }

    /** RabbitMQ may deliver an event twice (§5.5): it is stored once. */
    @Test
    void theSameEventTwiceIsStoredOnce() {
        String reference = reference();
        EventEnvelope<Map<String, Object>> event = envelope("transfer.completed", reference, NOW,
                payload(reference, "120.00", null));

        send(event);
        send(event);
        String marker = reference();
        publish("transfer.completed", marker, NOW, payload(marker, "1.00", null));
        // The marker was sent after both copies: once it is stored, both copies have been handled.
        awaitOutcome(marker);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transfer_outcomes WHERE transfer_reference = ?", Integer.class, reference))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE consumer = 'fraud-service' AND event_id = ?",
                Integer.class, event.eventId().toString())).isEqualTo(1);
    }

    /** A broken event is retried, then parked in fraud.events.dlq for a person, never half-stored. */
    @Test
    void brokenEventGoesToTheDeadLetterQueue() {
        amqpAdmin.purgeQueue(DLQ, false);
        String reference = reference();
        Map<String, Object> payload = payload(reference, "10.00", null);
        payload.remove("amount");

        publish("transfer.completed", reference, NOW, payload);

        // Wait for this test's message; skip anything older that was parked there.
        await().atMost(WAIT).until(() -> {
            Message dead = rabbitTemplate.receive(DLQ);
            return dead != null && new String(dead.getBody()).contains(reference);
        });
        assertThat(jdbcTemplate.queryForList(
                "SELECT id FROM transfer_outcomes WHERE transfer_reference = ?", reference)).isEmpty();
    }

    // ---------------------------------------------------------------- the rules use them

    /** Done when: NEW_DESTINATION knows the people this account has already paid. */
    @Test
    void completedTransferMakesTheDestinationKnown() {
        TransferCheck big = check(to, "5000.00");
        assertThat(engine.assess(big).triggeredRules()).containsExactly("NEW_DESTINATION");

        String reference = reference();
        publish("transfer.completed", reference, NOW.minus(Duration.ofDays(2)), payload(reference, "200.00", null));
        awaitOutcome(reference);

        assertThat(engine.assess(big).triggeredRules()).isEmpty();
        // Still new for anyone else.
        assertThat(engine.assess(check(to + 1_000_000, "5000.00")).triggeredRules())
                .containsExactly("NEW_DESTINATION");
    }

    /**
     * Done when: REPEATED_FAILURES counts FAILED and REJECTED in the last hour, but not the customer's
     * own cancellations, nor failures older than an hour.
     */
    @Test
    void threeFailuresInAnHourTriggerRepeatedFailures() {
        publishOutcome("transfer.failed", NOW.minus(Duration.ofMinutes(10)), "INSUFFICIENT_FUNDS");
        publishOutcome("transfer.rejected", NOW.minus(Duration.ofMinutes(20)), null);
        publishOutcome("transfer.failed", NOW.minus(Duration.ofMinutes(30)), "CANCELLED");
        publishOutcome("transfer.failed", NOW.minus(Duration.ofMinutes(61)), "DAILY_LIMIT_EXCEEDED");
        assertThat(engine.assess(check(to, "100.00")).triggeredRules()).isEmpty();

        publishOutcome("transfer.failed", NOW.minus(Duration.ofMinutes(40)), "EXPIRED");

        assertThat(engine.assess(check(to, "100.00")).triggeredRules()).containsExactly("REPEATED_FAILURES");
    }

    // ---------------------------------------------------------------- helpers

    private void publishOutcome(String type, Instant occurredAt, String code) {
        String reference = reference();
        publish(type, reference, occurredAt, payload(reference, "100.00", code));
        awaitOutcome(reference);
    }

    private TransferCheck check(long toAccount, String amount) {
        return new TransferCheck(reference(), 7, from, toAccount, new BigDecimal(amount));
    }

    /** The fields the ledger's TransferCompleted/Failed/RejectedEvent records carry. */
    private Map<String, Object> payload(String reference, String amount, String code) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transferRef", reference);
        payload.put("userId", 7);
        payload.put("fromAccountId", from);
        payload.put("toAccountId", to);
        payload.put("amount", new BigDecimal(amount));
        payload.put("currency", "MAD");
        if (code != null) {
            payload.put("code", code);
        }
        return payload;
    }

    private void publish(String type, String reference, Instant occurredAt, Map<String, Object> payload) {
        send(envelope(type, reference, occurredAt, payload));
    }

    private static EventEnvelope<Map<String, Object>> envelope(
            String type, String reference, Instant occurredAt, Map<String, Object> payload) {
        return new EventEnvelope<>(UUID.randomUUID(), type, 1, occurredAt, "ledger-service",
                "transfer:" + reference, 1, payload);
    }

    /** Built like the outbox publisher builds it: the envelope as JSON text, persistent. */
    private void send(EventEnvelope<?> event) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(event.eventId().toString());
        Message message = MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                .andProperties(properties).build();
        rabbitTemplate.send(BankingTopology.EVENTS_EXCHANGE, event.eventType(), message);
    }

    private Map<String, Object> awaitOutcome(String reference) {
        String sql = """
                SELECT status, from_account_id, to_account_id, amount, failure_code, occurred_at
                FROM transfer_outcomes WHERE transfer_reference = ?
                """;
        List<Map<String, Object>> rows = await().atMost(WAIT)
                .until(() -> jdbcTemplate.queryForList(sql, reference), list -> !list.isEmpty());
        return rows.get(0);
    }

    private static String reference() {
        return UUID.randomUUID().toString();
    }
}

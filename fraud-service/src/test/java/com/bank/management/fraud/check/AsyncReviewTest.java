package com.bank.management.fraud.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.fraud.outcome.FraudEventListener;
import com.bank.management.fraud.rule.RiskAssessment.Decision;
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
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.10: the asynchronous review (DESIGN §9). A transfer the ledger completed without fraud's
 * answer ({@code UNCHECKED}) is judged when its {@code transfer.completed} arrives.
 *
 * <p>The events go straight to {@link FraudEventListener#receive}, the method RabbitMQ calls, with a
 * message built like the ledger's outbox builds it. So the whole consumer path runs (idempotency,
 * one transaction), without a broker: {@code TransferOutcomeEventsTest} already covers the queue.
 *
 * <p>The clock is pinned to 14:00 Casablanca time (June 2026). Each test uses its own accounts.
 */
@SpringBootTest
@ActiveProfiles("test")
class AsyncReviewTest {
    private static final Instant NOW = Instant.parse("2026-06-15T13:00:00Z");
    /** 01:00 in Casablanca (UTC+1 in June). */
    private static final Instant NIGHT = Instant.parse("2026-06-15T00:00:00Z");
    private static final AtomicLong ACCOUNTS = new AtomicLong(80_000);

    @Autowired
    private FraudEventListener listener;

    @Autowired
    private FraudCheckService fraudCheckService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestClock clock;

    private long from;
    private long to;

    @BeforeEach
    void freshAccounts() {
        from = ACCOUNTS.incrementAndGet();
        to = ACCOUNTS.incrementAndGet();
        clock.pinAt(NOW);
    }

    // ---------------------------------------------------------------- Done when

    /**
     * Done when: a risky UNCHECKED transfer raises an alert. Five small transfers went through while
     * fraud was down; each review saves its row, so the sixth finds five before it: VELOCITY (50) →
     * REVIEW, MEDIUM.
     */
    @Test
    void aRiskyUncheckedTransferRaisesAnAlert() {
        for (int i = 5; i >= 1; i--) {
            String earlier = completedUnchecked("150.00", NOW.minus(Duration.ofMinutes(i)));
            assertThat(checkRow(earlier).get("decision")).isEqualTo("ALLOW");
            assertThat(alerts(earlier)).isEmpty();
        }

        String reference = completedUnchecked("150.00", NOW);

        Map<String, Object> check = checkRow(reference);
        assertThat(check.get("decision")).isEqualTo("REVIEW");
        assertThat(((Number) check.get("score")).intValue()).isEqualTo(50);
        assertThat(rules((String) check.get("triggered_rules"))).containsExactly("VELOCITY");

        List<Map<String, Object>> alerts = alerts(reference);
        assertThat(alerts).hasSize(1);
        Map<String, Object> alert = alerts.get(0);
        assertThat(alert.get("decision")).isEqualTo("REVIEW");
        assertThat(alert.get("severity")).isEqualTo("MEDIUM");
        assertThat(alert.get("status")).isEqualTo("OPEN");
        assertThat(((Number) alert.get("user_id")).longValue()).isEqualTo(7L);
        assertThat(((Number) alert.get("account_id")).longValue()).isEqualTo(from);
        // MEDIUM: staff look at it, the ledger isn't told to freeze anything.
        assertThat(raisedEvents(alert)).isEmpty();
        // The outcome is stored too, in the same transaction.
        assertThat(outcomeStatus(reference)).isEqualTo("COMPLETED");
    }

    /**
     * VELOCITY 50 + REPEATED_FAILURES 30 = 80 → BLOCK, CRITICAL. The money has moved already, but the
     * ledger is still told, so it freezes the account before the next transfer.
     */
    @Test
    void aCriticalReviewTellsTheLedgerToFreezeTheAccount() {
        for (int i = 1; i <= 3; i++) {
            outcome("transfer.failed", NOW.minus(Duration.ofMinutes(20 + i)), "INSUFFICIENT_FUNDS");
        }
        for (int i = 5; i >= 1; i--) {
            completedUnchecked("150.00", NOW.minus(Duration.ofMinutes(i)));
        }

        String reference = completedUnchecked("150.00", NOW);

        Map<String, Object> alert = alerts(reference).get(0);
        assertThat(alert.get("decision")).isEqualTo("BLOCK");
        assertThat(alert.get("severity")).isEqualTo("CRITICAL");
        assertThat(((Number) alert.get("risk_score")).intValue()).isEqualTo(80);
        assertThat(rules((String) alert.get("triggered_rules"))).containsExactly("VELOCITY", "REPEATED_FAILURES");
        List<Map<String, Object>> events = raisedEvents(alert);
        assertThat(events).hasSize(1);
        assertThat((String) events.get(0).get("payload")).contains(reference);
    }

    // ---------------------------------------------------------------- what is judged, and when

    @Test
    void aQuietUncheckedTransferIsSavedWithoutAlert() {
        String reference = completedUnchecked("150.00", NOW.minus(Duration.ofMinutes(2)));

        Map<String, Object> check = checkRow(reference);
        assertThat(check.get("decision")).isEqualTo("ALLOW");
        assertThat(((Number) check.get("score")).intValue()).isZero();
        assertThat(alerts(reference)).isEmpty();
        assertThat(outcomeStatus(reference)).isEqualTo("COMPLETED");
    }

    /** ALLOW, REVIEW (released by staff) or no decision: fraud judged those already, or there is nothing to judge. */
    @Test
    void onlyUncheckedTransfersAreReviewed() {
        String allowed = completed("150.00", NOW, "ALLOW");
        String released = completed("150.00", NOW, "REVIEW");
        String noDecision = completed("150.00", NOW, null);

        for (String reference : List.of(allowed, released, noDecision)) {
            assertThat(checkRows(reference)).isEmpty();
            assertThat(outcomeStatus(reference)).isEqualTo("COMPLETED");
        }
    }

    /**
     * The rules judge the moment of the transfer, not the moment the event is read: at 01:00 it is a
     * night transfer, even read at 14:00. The row is stamped with that moment too.
     */
    @Test
    void theRulesJudgeTheMomentOfTheTransfer() {
        String reference = completedUnchecked("2500.00", NIGHT);

        Map<String, Object> check = checkRow(reference);
        assertThat(rules((String) check.get("triggered_rules"))).containsExactly("NIGHT_ACTIVITY");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT created_at FROM check_requests WHERE transfer_reference = ?", Timestamp.class, reference)
                .toInstant()).isEqualTo(NIGHT);
    }

    /** The review runs before the outcome is stored: this transfer doesn't make its own destination known. */
    @Test
    void theTransferItselfDoesNotMakeItsDestinationKnown() {
        String reference = completedUnchecked("3500.00", NOW);

        assertThat(rules((String) checkRow(reference).get("triggered_rules"))).containsExactly("NEW_DESTINATION");
        assertThat(outcomeStatus(reference)).isEqualTo("COMPLETED");
    }

    // ---------------------------------------------------------------- one check per transfer

    /**
     * The pre-check answered, but too late for the ledger (it waits 800 ms): the transfer went through
     * UNCHECKED. Fraud already judged it and raised its alert, so the review adds nothing.
     */
    @Test
    void aTransferThePreCheckAlreadyJudgedIsNotJudgedAgain() {
        String reference = reference();
        FraudCheckResponse answer = fraudCheckService.check(
                new FraudCheckRequest(reference, 7L, from, to, new BigDecimal("25000.00")));
        assertThat(answer.decision()).isEqualTo(Decision.REVIEW);

        send(envelope("transfer.completed", reference, NOW, payload(reference, "25000.00", "UNCHECKED", null)));

        assertThat(checkRows(reference)).hasSize(1);
        assertThat(alerts(reference)).hasSize(1);
        assertThat(outcomeStatus(reference)).isEqualTo("COMPLETED");
    }

    /** RabbitMQ delivers at least once: the same event twice is reviewed once. */
    @Test
    void theSameEventTwiceIsReviewedOnce() {
        for (int i = 5; i >= 1; i--) {
            completedUnchecked("150.00", NOW.minus(Duration.ofMinutes(i)));
        }
        String reference = reference();
        EventEnvelope<Map<String, Object>> event =
                envelope("transfer.completed", reference, NOW, payload(reference, "150.00", "UNCHECKED", null));

        send(event);
        send(event);

        assertThat(checkRows(reference)).hasSize(1);
        assertThat(alerts(reference)).hasSize(1);
    }

    // ---------------------------------------------------------------- helpers

    private String completedUnchecked(String amount, Instant occurredAt) {
        return completed(amount, occurredAt, "UNCHECKED");
    }

    private String completed(String amount, Instant occurredAt, String fraudDecision) {
        String reference = reference();
        send(envelope("transfer.completed", reference, occurredAt, payload(reference, amount, fraudDecision, null)));
        return reference;
    }

    private void outcome(String type, Instant occurredAt, String code) {
        String reference = reference();
        send(envelope(type, reference, occurredAt, payload(reference, "100.00", null, code)));
    }

    /** The fields of the ledger's TransferCompletedEvent (and Failed/Rejected, which add {@code code}). */
    private Map<String, Object> payload(String reference, String amount, String fraudDecision, String code) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transferRef", reference);
        payload.put("userId", 7);
        payload.put("fromAccountId", from);
        payload.put("toAccountId", to);
        payload.put("toUserId", 8);
        payload.put("amount", new BigDecimal(amount));
        payload.put("currency", "MAD");
        payload.put("fraudDecision", fraudDecision);
        if (code != null) {
            payload.put("code", code);
        }
        return payload;
    }

    private static EventEnvelope<Map<String, Object>> envelope(
            String type, String reference, Instant occurredAt, Map<String, Object> payload) {
        return new EventEnvelope<>(UUID.randomUUID(), type, 1, occurredAt, "ledger-service",
                "transfer:" + reference, 1, payload);
    }

    /** Built like the outbox publisher builds it, then handed to the listener as RabbitMQ would. */
    private void send(EventEnvelope<?> event) {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setMessageId(event.eventId().toString());
        properties.setReceivedRoutingKey(event.eventType());
        Message message = MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                .andProperties(properties).build();
        listener.receive(message);
    }

    private Map<String, Object> checkRow(String reference) {
        List<Map<String, Object>> rows = checkRows(reference);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private List<Map<String, Object>> checkRows(String reference) {
        return jdbcTemplate.queryForList(
                "SELECT decision, score, triggered_rules, created_at FROM check_requests WHERE transfer_reference = ?",
                reference);
    }

    private List<Map<String, Object>> alerts(String reference) {
        return jdbcTemplate.queryForList(
                """
                SELECT id, user_id, account_id, decision, severity, status, risk_score, triggered_rules
                FROM fraud_alerts WHERE transfer_reference = ?
                """,
                reference);
    }

    private List<Map<String, Object>> raisedEvents(Map<String, Object> alert) {
        return jdbcTemplate.queryForList(
                """
                SELECT payload FROM outbox_events
                WHERE event_type = 'fraud.alert.raised' AND aggregate_type = 'fraud-alert' AND aggregate_id = ?
                """,
                String.valueOf(alert.get("id")));
    }

    private String outcomeStatus(String reference) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM transfer_outcomes WHERE transfer_reference = ?", String.class, reference);
    }

    private List<String> rules(String json) {
        return List.of(objectMapper.readValue(json, String[].class));
    }

    private static String reference() {
        return UUID.randomUUID().toString();
    }
}

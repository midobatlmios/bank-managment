package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.ledger.config.LedgerMessagingConfiguration;
import com.bank.management.ledger.fraud.FraudAlertEventListener;
import com.bank.management.ledger.fraud.FraudCheckResponse;
import com.bank.management.ledger.fraud.FraudDecision;
import com.bank.management.ledger.test.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * Task 5.8: what the ledger does with fraud-service's alert events (DESIGN §5.3, §8.5 "Held transfers",
 * §8.9). One test per path, including the held transfer failing for insufficient funds.
 *
 * <p>Each event goes through the real listener method as a real RabbitMQ message body, so reading the
 * JSON and the once-only check ({@code processed_events}) run too, only without the broker: a test can
 * send exactly one copy, or the same copy twice, and check the result right after.
 * {@code FraudAlertQueueTest} covers the broker part.
 *
 * <p>Held transfers are made the real way: the customer sends one and the fraud stub answers REVIEW.
 * Seeded CURRENT product: overdraft 1,000, per-transfer 2,000, daily 5,000.
 */
class FraudAlertEventsTest extends TransferTestSupport {
    /** Alert ids are unique per freeze (uk_freeze_ext), and the database is wiped per class, not per test. */
    private static final AtomicLong ALERTS = new AtomicLong(ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000));

    @Autowired
    private FraudAlertEventListener listener;

    @Autowired
    private TestClock clock;

    private long alertId;

    @BeforeEach
    void newAlert() {
        alertId = ALERTS.incrementAndGet();
    }

    // ---------------------------------------------------------------- fraud.alert.raised

    @Test
    void aCriticalAlertFreezesTheAccountOnce() throws Exception {
        String reference = heldTransfer("100.00");

        Message first = raised(reference, "CRITICAL");
        deliver(first);                  // the same copy again, as RabbitMQ may redeliver it
        raised(reference, "CRITICAL");   // a new event for the same alert: still one freeze

        Map<String, Object> freeze = fraudFreeze();
        assertEquals(alice.getId(), ((Number) freeze.get("account_id")).longValue());
        assertNull(freeze.get("released_at"));
        assertNull(freeze.get("created_by"), "no person froze it");
        assertEquals(1, fraudFreezes());
        assertEquals(1, freezeEvents("account.frozen"));

        // Frozen: no money can leave the account now.
        transfer(aliceId, key(), alice, bob, "10.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ACCOUNT_FROZEN"));
    }

    @Test
    void anAlertBelowCriticalFreezesNothing() throws Exception {
        String reference = heldTransfer("100.00");

        raised(reference, "HIGH");

        assertEquals(0, fraudFreezes());
        assertEquals(0, activeFreezes());
        assertEquals(0, freezeEvents("account.frozen"));
    }

    // ---------------------------------------------------------------- FALSE_POSITIVE

    @Test
    void falsePositiveReleasesTheFreezeAndCompletesTheHeldTransfer() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");
        raised(reference, "CRITICAL");

        resolved(reference, "FALSE_POSITIVE");

        Map<String, Object> row = transferRow(reference);
        assertEquals("COMPLETED", row.get("status"));
        assertNotNull(row.get("journal_entry_id"));
        assertNotNull(row.get("completed_at"));
        assertNull(row.get("failure_code"));
        assertEquals("FRAUD_REVIEW", row.get("hold_reason"), "the history still shows it was held, and why");
        assertEquals(1, journalEntries(reference));
        assertBalance(alice, "200.00");
        assertBalance(bob, "800.00");
        JsonNode completed = singleEvent("transfer.completed", row).get("payload");
        assertEquals(bobId, completed.get("toUserId").asLong());
        assertEquals("REVIEW", completed.get("fraudDecision").asString());

        assertNotNull(fraudFreeze().get("released_at"));
        assertEquals(0, activeFreezes());
        assertEquals(1, freezeEvents("account.unfrozen"));
    }

    /** The Done-when case: by the time staff clear the alert, the money is gone. */
    @Test
    void theHeldTransferFailsWhenTheMoneyIsGoneByNow() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");
        // While the alert waits for staff, Alice spends 1,900: 1,000 − 1,900 = −900.
        // 800 more would be −1,700, past the 1,000 overdraft.
        transfer(aliceId, key(), alice, bob, "1900.00").andExpect(status().isCreated());
        raised(reference, "CRITICAL");

        resolved(reference, "FALSE_POSITIVE");

        Map<String, Object> row = transferRow(reference);
        assertEquals("FAILED", row.get("status"));
        assertEquals("INSUFFICIENT_FUNDS", row.get("failure_code"));
        assertNull(row.get("journal_entry_id"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "-900.00");
        assertBalance(bob, "1900.00");
        assertEquals("INSUFFICIENT_FUNDS", singleEvent("transfer.failed", row).get("payload").get("code").asString());
        assertTrue(events("transfer.completed", row).isEmpty());
        // The attempt rolled back, its freeze release with it. The FAILED transaction released it again.
        assertNotNull(fraudFreeze().get("released_at"));
        assertEquals(0, activeFreezes());
        assertEquals(1, freezeEvents("account.unfrozen"));
    }

    @Test
    void anotherFreezeStillStopsTheHeldTransfer() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("100.00");
        raised(reference, "CRITICAL");
        freeze(alice);   // a MANUAL freeze from staff, for another reason

        resolved(reference, "FALSE_POSITIVE");

        Map<String, Object> row = transferRow(reference);
        assertEquals("FAILED", row.get("status"));
        assertEquals("ACCOUNT_FROZEN", row.get("failure_code"));
        assertBalance(alice, "1000.00");
        // Only the alert's own freeze goes. The manual one stays, so no "unfrozen" event.
        assertNotNull(fraudFreeze().get("released_at"));
        assertEquals(1, activeFreezes());
        assertEquals(0, freezeEvents("account.unfrozen"));
    }

    @Test
    void theHeldAmountCountsOnceAgainstTheDailyLimit() throws Exception {
        // Limit 1,000, hold of 800. The day's sum already holds the 800 (ON_HOLD counts); counting it
        // again would make 1,600 and refuse the transfer for its own amount.
        alice = testAccounts.aCustomerAccount().ownedBy(aliceId).withDailyTransferLimit("1000.00").create();
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");

        resolved(reference, "FALSE_POSITIVE");

        assertEquals("COMPLETED", transferRow(reference).get("status"));
        assertBalance(alice, "200.00");
    }

    @Test
    void theDailyLimitIsStillCheckedWhenTheHoldRuns() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");
        transfer(aliceId, key(), alice, bob, "300.00").andExpect(status().isCreated());
        // Staff lower the limit while the alert waits: 300 + 800 = 1,100 > 1,000.
        jdbcTemplate.update("UPDATE ledger_accounts SET daily_transfer_limit = 1000.00 WHERE id = ?", alice.getId());

        resolved(reference, "FALSE_POSITIVE");

        Map<String, Object> row = transferRow(reference);
        assertEquals("FAILED", row.get("status"));
        assertEquals("DAILY_LIMIT_EXCEEDED", row.get("failure_code"));
        assertBalance(alice, "700.00");
    }

    @Test
    void theSameResolutionTwiceRunsTheTransferOnce() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("300.00");

        Message resolution = resolved(reference, "FALSE_POSITIVE");
        deliver(resolution);                     // the same copy again: processed_events skips it
        resolved(reference, "FALSE_POSITIVE");   // a copy with a new id: the transfer isn't ON_HOLD any more

        assertEquals(1, journalEntries(reference));
        assertBalance(alice, "700.00");
        assertBalance(bob, "300.00");
        assertEquals(1, events("transfer.completed", transferRow(reference)).size());
    }

    // ---------------------------------------------------------------- CONFIRMED_FRAUD

    @Test
    void confirmedFraudRejectsTheHeldTransferAndKeepsTheFreeze() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");
        raised(reference, "CRITICAL");

        resolved(reference, "CONFIRMED_FRAUD");

        Map<String, Object> row = transferRow(reference);
        assertEquals("REJECTED", row.get("status"));
        assertEquals("TRANSFER_REJECTED", row.get("failure_code"));
        assertNull(row.get("journal_entry_id"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "1000.00");
        assertBalance(bob, "0.00");
        assertEquals(1, events("transfer.rejected", row).size());
        // The account was really misused: it stays frozen until an admin releases it (§5.3).
        assertNull(fraudFreeze().get("released_at"));
        assertEquals(1, activeFreezes());
        assertEquals(0, freezeEvents("account.unfrozen"));
    }

    // ---------------------------------------------------------------- nothing left to run

    @Test
    void aBlockedTransferOnlyGetsItsFreezeReleased() throws Exception {
        deposit(alice, "1000.00");
        fraudClient.setDecision(FraudDecision.BLOCK);
        transfer(aliceId, key(), alice, bob, "800.00").andExpect(status().isUnprocessableContent());
        fraudClient.reset();
        String reference = (String) latestTransferFrom(alice).get("reference");
        raised(reference, "CRITICAL");

        resolved(reference, "FALSE_POSITIVE");

        Map<String, Object> row = transferRow(reference);
        assertEquals("REJECTED", row.get("status"), "a BLOCK is final: the customer sends it again if they want");
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "1000.00");
        assertEquals(0, activeFreezes());
        assertEquals(1, freezeEvents("account.unfrozen"));
    }

    @Test
    void aCancelledHoldStaysCancelled() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");
        long id = ((Number) transferRow(reference).get("id")).longValue();
        mockMvc.perform(post("/api/transfers/{id}/cancel", id).with(asCustomer(aliceId)))
                .andExpect(status().isOk());

        resolved(reference, "FALSE_POSITIVE");

        assertEquals("CANCELLED", transferRow(reference).get("status"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "1000.00");
    }

    @Test
    void aHoldWhoseTimeIsUpIsLeftToTheExpiryJob() throws Exception {
        deposit(alice, "1000.00");
        String reference = heldTransfer("800.00");
        clock.pinAt(Instant.now().plus(Duration.ofHours(49)));

        resolved(reference, "FALSE_POSITIVE");

        assertEquals("ON_HOLD", transferRow(reference).get("status"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "1000.00");
    }

    // ---------------------------------------------------------------- broken events

    @Test
    void anUnknownOutcomeFailsAndChangesNothing() throws Exception {
        String reference = heldTransfer("100.00");
        Message broken = event("fraud.alert.resolved", resolvedPayload(reference, "MAYBE"));

        assertThrows(IllegalArgumentException.class, () -> listener.receive(broken));

        assertEquals("ON_HOLD", transferRow(reference).get("status"));
        // Not marked as handled: RabbitMQ retries it, then parks it in ledger.events.dlq.
        assertEquals(0, processed(broken));
    }

    @Test
    void anAlertAboutAnotherAccountIsRefused() throws Exception {
        String reference = heldTransfer("100.00");
        Map<String, Object> payload = resolvedPayload(reference, "FALSE_POSITIVE");
        payload.put("accountId", bob.getId());
        Message wrong = event("fraud.alert.resolved", payload);

        assertThrows(IllegalStateException.class, () -> listener.receive(wrong));

        assertEquals("ON_HOLD", transferRow(reference).get("status"));
        assertEquals(0, journalEntries(reference));
        assertEquals(0, processed(wrong));
    }

    // ---------------------------------------------------------------- helpers

    /** A transfer the fraud check put ON_HOLD (REVIEW), sent the way a customer sends it. */
    private String heldTransfer(String amount) throws Exception {
        fraudClient.setResponse(new FraudCheckResponse(FraudDecision.REVIEW, 65, List.of("NEW_PAYEE")));
        JsonNode body = read(transfer(aliceId, key(), alice, bob, amount).andExpect(status().isAccepted()));
        fraudClient.reset();
        return body.get("reference").asString();
    }

    private Message raised(String reference, String severity) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("alertId", alertId);
        payload.put("userId", aliceId);
        payload.put("accountId", alice.getId());
        payload.put("transferRef", reference);
        payload.put("severity", severity);
        return deliver(event("fraud.alert.raised", payload));
    }

    private Message resolved(String reference, String outcome) {
        return deliver(event("fraud.alert.resolved", resolvedPayload(reference, outcome)));
    }

    /** The fields of fraud-service's AlertEvents.Resolved (§11). Mutable, so a test can break one. */
    private Map<String, Object> resolvedPayload(String reference, String outcome) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("alertId", alertId);
        payload.put("userId", aliceId);
        payload.put("accountId", alice.getId());
        payload.put("transferRef", reference);
        payload.put("outcome", outcome);
        return payload;
    }

    /** Built like fraud-service's outbox publisher builds it: the envelope as JSON, its id as message id. */
    private Message event(String type, Map<String, Object> payload) {
        EventEnvelope<Map<String, Object>> envelope = new EventEnvelope<>(
                UUID.randomUUID(), type, 1, Instant.now(), "fraud-service", "fraud-alert:" + alertId, 1, payload);
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setMessageId(envelope.eventId().toString());
        return MessageBuilder.withBody(objectMapper.writeValueAsBytes(envelope)).andProperties(properties).build();
    }

    private Message deliver(Message message) {
        listener.receive(message);
        return message;
    }

    private Map<String, Object> fraudFreeze() {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM account_freezes WHERE type = 'FRAUD' AND external_ref = ?", Long.toString(alertId));
    }

    private int fraudFreezes() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM account_freezes WHERE type = 'FRAUD' AND external_ref = ?",
                Integer.class, Long.toString(alertId));
    }

    private int activeFreezes() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM account_freezes WHERE account_id = ? AND released_at IS NULL",
                Integer.class, alice.getId());
    }

    /** account.frozen / account.unfrozen events about Alice's freezes (the aggregate is the freeze). */
    private int freezeEvents(String eventType) {
        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM outbox_events e
                JOIN account_freezes f ON e.aggregate_id = CAST(f.id AS CHAR)
                WHERE e.event_type = ? AND e.aggregate_type = 'account_freeze' AND f.account_id = ?
                """,
                Integer.class, eventType, alice.getId());
    }

    private int processed(Message message) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, LedgerMessagingConfiguration.CONSUMER, message.getMessageProperties().getMessageId());
    }
}

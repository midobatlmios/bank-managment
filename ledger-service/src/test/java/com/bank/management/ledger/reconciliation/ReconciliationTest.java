package com.bank.management.ledger.reconciliation;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.ledger.test.TestAccounts;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reconciliation (DESIGN §8.7), task 2.8. "Done when": a balance corrupted on purpose with SQL
 * gives MISMATCH. Each corruption here goes around PostingService on purpose (the one thing the
 * rest of the code must never do), and is undone in {@code finally}: the after-each-test check
 * ({@code ReconciliationAfterEachTestListener}) would otherwise fail this test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReconciliationTest {
    private static final long ADMIN_ID = 301;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private ReconciliationChecks reconciliationChecks;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void healthyLedgerIsOkAndRaisesNoAlert() throws Exception {
        // Other tests of this class may already have committed money (random order), so the
        // totals are compared with a "before" picture, not with fixed numbers.
        java.math.BigDecimal before = new java.math.BigDecimal(
                reconciliationChecks.check().trialBalance().get(0).debitNormalTotal());
        testAccounts.aCustomerAccount().withBalance("250.00").create();
        String expected = before.add(new java.math.BigDecimal("250.00")).toPlainString();

        JsonNode run = runThroughApi();

        assertEquals("OK", run.get("status").asString());
        assertNotNull(run.get("finishedAt"));
        JsonNode details = run.get("details");
        assertEquals(0, details.get("unbalancedEntryCount").asInt());
        assertEquals(0, details.get("balanceMismatchCount").asInt());
        JsonNode mad = details.get("trialBalance").get(0);
        assertEquals("MAD", mad.get("currency").asString());
        assertTrue(mad.get("balanced").asBoolean());
        // 250.00 more cash in the vault (debit-normal) and owed to the customer (credit-normal).
        assertEquals(expected, mad.get("debitNormalTotal").asString());
        assertEquals(expected, mad.get("creditNormalTotal").asString());
        assertEquals(0, failedEvents(run.get("id").asLong()));
    }

    /** The "Done when" test: one balance changed by SQL, around PostingService. */
    @Test
    void balanceChangedBySqlIsAMismatchAndRaisesTheAlert() throws Exception {
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("100.00").create();
        jdbcTemplate.update("UPDATE ledger_accounts SET balance = balance + 1 WHERE id = ?", account.getId());
        try {
            JsonNode run = runThroughApi();

            assertEquals("MISMATCH", run.get("status").asString());
            JsonNode details = run.get("details");
            assertEquals(1, details.get("balanceMismatchCount").asInt());
            JsonNode mismatch = details.get("balanceMismatches").get(0);
            assertEquals(account.getId(), mismatch.get("accountId").asLong());
            assertEquals("101.00", mismatch.get("cachedBalance").asString());
            assertEquals("100.00", mismatch.get("balanceFromPostings").asString());
            assertEquals("100.00", mismatch.get("lastBalanceAfter").asString());
            // The postings themselves are fine: checks 1 and 3 stay clean.
            assertEquals(0, details.get("unbalancedEntryCount").asInt());
            assertTrue(details.get("trialBalance").get(0).get("balanced").asBoolean());

            // The alert: one reconciliation.failed event, in the same transaction as the result.
            long runId = run.get("id").asLong();
            assertEquals(1, failedEvents(runId));
            JsonNode event = objectMapper.readTree(jdbcTemplate.queryForObject(
                    "SELECT payload FROM outbox_events WHERE event_type = 'reconciliation.failed' AND aggregate_id = ?",
                    String.class, String.valueOf(runId)));
            assertEquals(runId, event.get("payload").get("runId").asLong());
            assertEquals(1, event.get("payload").get("mismatchCount").asInt());
            assertEquals("reconciliation_run:" + runId, event.get("aggregateId").asString());
        } finally {
            jdbcTemplate.update("UPDATE ledger_accounts SET balance = balance - 1 WHERE id = ?", account.getId());
        }
    }

    /** A posting amount changed by SQL breaks all three checks at once. */
    @Test
    void postingChangedBySqlFailsEveryCheck() {
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("100.00").create();
        long postingId = jdbcTemplate.queryForObject(
                "SELECT id FROM postings WHERE account_id = ?", Long.class, account.getId());
        long entryId = jdbcTemplate.queryForObject(
                "SELECT entry_id FROM postings WHERE id = ?", Long.class, postingId);
        jdbcTemplate.update("UPDATE postings SET amount = amount + 5 WHERE id = ?", postingId);
        try {
            ReconciliationRunResponse run = reconciliationService.run();

            assertEquals(ReconciliationStatus.MISMATCH, run.status());
            assertEquals(List.of(entryId), longs(run.details().get("unbalancedEntryIds")));
            assertEquals(1, run.details().get("balanceMismatchCount").asInt());
            assertEquals("105.00", run.details().get("balanceMismatches").get(0).get("balanceFromPostings").asString());
            assertTrue(!run.details().get("trialBalance").get(0).get("balanced").asBoolean());
            assertEquals(3, failedEventPayload(run.id()).get("mismatchCount").asInt());
        } finally {
            jdbcTemplate.update("UPDATE postings SET amount = amount - 5 WHERE id = ?", postingId);
        }
    }

    /** Check 2's second half: the last posting's balance_after must equal the cached balance. */
    @Test
    void wrongBalanceAfterOnTheLastPostingIsAMismatch() {
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("100.00").create();
        testAccounts.deposit(account, "20.00");
        long lastPosting = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM postings WHERE account_id = ?", Long.class, account.getId());
        jdbcTemplate.update("UPDATE postings SET balance_after = 999.00 WHERE id = ?", lastPosting);
        try {
            ReconciliationRunResponse run = reconciliationService.run();

            assertEquals(ReconciliationStatus.MISMATCH, run.status());
            JsonNode mismatch = run.details().get("balanceMismatches").get(0);
            assertEquals("120.00", mismatch.get("cachedBalance").asString());
            assertEquals("120.00", mismatch.get("balanceFromPostings").asString());
            assertEquals("999.00", mismatch.get("lastBalanceAfter").asString());
        } finally {
            jdbcTemplate.update("UPDATE postings SET balance_after = 120.00 WHERE id = ?", lastPosting);
        }
    }

    /** The run itself crashes: the row says ERROR (it isn't left RUNNING) and the error goes on up. */
    @Test
    void crashingChecksLeaveAnErrorRun() {
        ReconciliationChecks broken = mock(ReconciliationChecks.class);
        when(broken.check()).thenThrow(new QueryTimeoutException("database too slow"));
        ReconciliationService service = new ReconciliationService(
                broken, jdbcTemplate, outboxService, transactionTemplate, objectMapper, java.time.Clock.systemUTC());

        assertThrows(QueryTimeoutException.class, service::run);

        ReconciliationRunResponse run = reconciliationService.findRuns(0, 1).content().get(0);
        assertEquals(ReconciliationStatus.ERROR, run.status());
        assertNotNull(run.finishedAt());
        assertEquals("QueryTimeoutException: database too slow", run.details().get("error").asString());
        assertEquals(0, failedEvents(run.id()), "an ERROR is not a mismatch: no reconciliation.failed");
    }

    @Test
    void runsAreListedNewestFirst() throws Exception {
        long first = reconciliationService.run().id();
        long second = reconciliationService.run().id();

        mockMvc.perform(get("/api/admin/reconciliation/runs").param("size", "2").with(asAdmin(ADMIN_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(second))
                .andExpect(jsonPath("$.content[1].id").value(first))
                .andExpect(jsonPath("$.content[0].status").value("OK"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2));
    }

    /** Task 6.11: the POST answers 202 at once; the result is read by id until it is no longer RUNNING. */
    private JsonNode runThroughApi() throws Exception {
        String body = mockMvc.perform(post("/api/admin/reconciliation/run").with(asAdmin(ADMIN_ID)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        long runId = objectMapper.readTree(body).get("id").asLong();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while (true) {
            JsonNode run = objectMapper.readTree(mockMvc.perform(
                            get("/api/admin/reconciliation/runs/" + runId).with(asAdmin(ADMIN_ID)))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString());
            if (!"RUNNING".equals(run.get("status").asString())) {
                return run;
            }
            assertTrue(System.nanoTime() < deadline, "run " + runId + " still RUNNING after 30 s");
            Thread.sleep(50);
        }
    }

    private int failedEvents(long runId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'reconciliation.failed' AND aggregate_id = ?",
                Integer.class, String.valueOf(runId));
    }

    private JsonNode failedEventPayload(long runId) {
        return objectMapper.readTree(jdbcTemplate.queryForObject(
                "SELECT payload FROM outbox_events WHERE event_type = 'reconciliation.failed' AND aggregate_id = ?",
                String.class, String.valueOf(runId))).get("payload");
    }

    private static List<Long> longs(JsonNode array) {
        List<Long> values = new java.util.ArrayList<>();
        array.forEach(value -> values.add(value.asLong()));
        return values;
    }
}

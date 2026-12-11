package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.serviceUnavailable;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.fraud.FraudCheckRequest;
import com.bank.management.ledger.fraud.FraudCheckResponse;
import com.bank.management.ledger.fraud.FraudDecision;
import com.bank.management.ledger.fraud.RealFraudClients;
import com.bank.management.ledger.jobs.FraudRecheckJob;
import com.bank.management.ledger.jobs.ScheduledJobs;
import com.bank.management.ledger.test.TestClock;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * Task 5.9: the fraud recheck job (DESIGN §8.5 "Held transfers", §8.6). Holds are made the real way:
 * fraud-service is down when the customer sends 2,000 (the smallest amount that is held, §8.5 step 5).
 *
 * <p>The "Done when" test uses the real HTTP client against a fake fraud-service (WireMock), so "down"
 * really is a 503 and "back" a real answer. The other tests use the stub, which records each request.
 *
 * <p>Alice starts with 3,000. Seeded CURRENT product: overdraft 1,000, per-transfer 2,000, daily 5,000.
 */
class FraudRecheckJobTest extends TransferTestSupport {
    private static final String PATH = "/internal/fraud/check";

    @RegisterExtension
    static final WireMockExtension FRAUD = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"))
            .build();

    @Autowired
    private FraudRecheckJob job;

    @Autowired
    private TransferTransactionService transactions;

    @Autowired
    private TestClock clock;

    @Autowired
    private ScheduledJobs scheduledJobs;

    @BeforeEach
    void startClean() {
        // The database is wiped per class, not per test: holds an earlier test left waiting would be
        // rechecked here too. Close them, so each test's job run sees only its own.
        jdbcTemplate.update("UPDATE transfers SET status = 'EXPIRED', failure_code = 'EXPIRED' WHERE status = 'ON_HOLD'");
        deposit(alice, "3000.00");
    }

    /** The "Done when": fraud down → hold; fraud back → the job completes the transfer. */
    @Test
    void fraudDownHoldsTheTransferAndTheJobCompletesItWhenFraudIsBack() throws Exception {
        // 5 s, not 800 ms: this test is about the recheck, not the time limit, and a cut-off call would
        // still reach WireMock (and be counted) after the client gave up on it.
        fraudClient.forwardTo(RealFraudClients.pointingAt(FRAUD.baseUrl(), Duration.ofSeconds(5)));
        FRAUD.stubFor(post(urlEqualTo(PATH)).willReturn(serviceUnavailable()));

        String reference = unavailableHold("2000.00");
        Map<String, Object> held = transferRow(reference);
        assertEquals("UNCHECKED", held.get("fraud_decision"));

        // Still down: the job leaves it as it is.
        FraudRecheckJob.Result stillDown = job.run();
        assertTrue(stillDown.fraudStillDown());
        assertEquals("ON_HOLD", transferRow(reference).get("status"));
        assertBalance(alice, "3000.00");

        // Back. (WireMock uses the newest matching stub.)
        FRAUD.stubFor(post(urlEqualTo(PATH)).willReturn(okJson("""
                {"decision":"ALLOW","score":20,"triggeredRules":[]}""")));
        FraudRecheckJob.Result back = job.run();

        assertFalse(back.fraudStillDown());
        assertEquals(1, back.count(RecheckOutcome.COMPLETED));
        Map<String, Object> row = transferRow(reference);
        assertEquals("COMPLETED", row.get("status"));
        assertEquals("ALLOW", row.get("fraud_decision"), "the real answer replaces UNCHECKED");
        assertEquals(20, ((Number) row.get("fraud_score")).intValue());
        assertEquals(1, journalEntries(reference));
        assertBalance(alice, "1000.00");
        assertBalance(bob, "2000.00");
        assertEquals("ALLOW", singleEvent("transfer.completed", row).get("payload").get("fraudDecision").asString());
        // Three calls (the transfer, the run while down, the run once back), every one about this very
        // transfer: fraud-service then knows the recheck is the same check (§9).
        FRAUD.verify(3, postRequestedFor(urlEqualTo(PATH)));
        FRAUD.verify(3, postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.transferReference", equalTo(reference))));
    }

    @Test
    void theRecheckSendsTheSameDetailsAsTheFirstCheck() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        FraudCheckRequest first = fraudClient.requests().get(0);
        fraudClient.reset();

        job.run();

        List<FraudCheckRequest> asked = fraudClient.requests();
        assertEquals(1, asked.size());
        FraudCheckRequest again = asked.get(0);
        assertEquals(reference, again.transferReference());
        assertEquals(first.transferReference(), again.transferReference());
        assertEquals(first.userId(), again.userId());
        assertEquals(first.fromAccountId(), again.fromAccountId());
        assertEquals(first.toAccountId(), again.toAccountId());
        assertEquals(0, first.amount().compareTo(again.amount()));
    }

    @Test
    void theRunStopsAtTheFirstUnavailableAnswer() throws Exception {
        fraudClient.setUnavailable();
        String older = unavailableHold("2000.00");
        String newer = unavailableHold("2000.00");
        fraudClient.clearRequests();

        FraudRecheckJob.Result result = job.run();

        // One call, not one per hold: while fraud is down, each would only wait for its timeout.
        assertTrue(result.fraudStillDown());
        assertEquals(1, fraudClient.requests().size());
        assertEquals(older, fraudClient.requests().get(0).transferReference(), "oldest first");
        assertEquals("ON_HOLD", transferRow(older).get("status"));
        assertEquals("ON_HOLD", transferRow(newer).get("status"));
    }

    @Test
    void reviewAtTheRecheckWaitsForStaff() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        Object expiresAt = transferRow(reference).get("hold_expires_at");
        fraudClient.setResponse(new FraudCheckResponse(FraudDecision.REVIEW, 70, List.of("HIGH_AMOUNT")));

        assertEquals(1, job.run().count(RecheckOutcome.IN_REVIEW));

        Map<String, Object> row = transferRow(reference);
        assertEquals("ON_HOLD", row.get("status"));
        assertEquals("FRAUD_REVIEW", row.get("hold_reason"));
        assertEquals("REVIEW", row.get("fraud_decision"));
        assertEquals(70, ((Number) row.get("fraud_score")).intValue());
        assertEquals(expiresAt, row.get("hold_expires_at"), "the 48 h still count from the transfer");
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "3000.00");
        assertEquals(1, events("transfer.held", row).size(), "no second 'held' event: the status didn't change");

        // Now it is staff's (task 5.8): the next run doesn't ask again.
        fraudClient.clearRequests();
        assertEquals(0, job.run().total());
        assertTrue(fraudClient.requests().isEmpty());
    }

    @Test
    void blockAtTheRecheckRejectsTheTransfer() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        fraudClient.setResponse(new FraudCheckResponse(FraudDecision.BLOCK, 90, List.of("HIGH_AMOUNT")));

        assertEquals(1, job.run().count(RecheckOutcome.REJECTED));

        Map<String, Object> row = transferRow(reference);
        assertEquals("REJECTED", row.get("status"));
        assertEquals("TRANSFER_REJECTED", row.get("failure_code"));
        assertEquals("BLOCK", row.get("fraud_decision"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "3000.00");
        assertEquals(1, events("transfer.rejected", row).size());
    }

    @Test
    void allowAtTheRecheckFailsWhenTheMoneyIsGoneByNow() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        // Fraud is back. Alice spends 2,100 while the hold waits: 3,000 − 2,100 = 900.
        // 2,000 more would be −1,100, past the 1,000 overdraft.
        fraudClient.reset();
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isCreated());

        assertEquals(1, job.run().count(RecheckOutcome.FAILED));

        Map<String, Object> row = transferRow(reference);
        assertEquals("FAILED", row.get("status"));
        assertEquals("INSUFFICIENT_FUNDS", row.get("failure_code"));
        assertEquals("ALLOW", row.get("fraud_decision"), "fraud did answer; the money was the problem");
        assertNull(row.get("journal_entry_id"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "900.00");
        assertBalance(bob, "2100.00");
        assertEquals("INSUFFICIENT_FUNDS", singleEvent("transfer.failed", row).get("payload").get("code").asString());
    }

    @Test
    void onlyHoldsStillWaitingForFraudAreAsked() throws Exception {
        // A REVIEW hold (staff's), a cancelled one, and one whose 48 h will be over.
        fraudClient.setDecision(FraudDecision.REVIEW);
        String review = read(transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isAccepted()))
                .get("reference").asString();
        fraudClient.setUnavailable();
        String cancelled = unavailableHold("2000.00");
        String expired = unavailableHold("2000.00");
        mockMvc.perform(post("/api/transfers/{id}/cancel", transferRow(cancelled).get("id")).with(asCustomer(aliceId)))
                .andExpect(status().isOk());
        fraudClient.reset();
        clock.pinAt(Instant.now().plus(Duration.ofHours(49)));

        FraudRecheckJob.Result result = job.run();

        assertEquals(0, result.total());
        assertTrue(fraudClient.requests().isEmpty());
        assertEquals("ON_HOLD", transferRow(review).get("status"));
        assertEquals("CANCELLED", transferRow(cancelled).get("status"));
        assertEquals("ON_HOLD", transferRow(expired).get("status"), "the expiry job's, not this one's");
    }

    @Test
    void aHoldCancelledDuringTheCallIsLeftAlone() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        long id = ((Number) transferRow(reference).get("id")).longValue();
        // The customer cancels while the job waits for fraud's answer.
        fraudClient.forwardTo(request -> {
            transactions.cancel(id, aliceId);
            return new FraudCheckResponse(FraudDecision.ALLOW, 10, List.of());
        });

        FraudRecheckJob.Result result = job.run();

        assertEquals(1, result.count(RecheckOutcome.NOTHING_TO_DO));
        Map<String, Object> row = transferRow(reference);
        assertEquals("CANCELLED", row.get("status"));
        assertEquals("UNCHECKED", row.get("fraud_decision"));
        assertEquals(0, journalEntries(reference));
        assertBalance(alice, "3000.00");
    }

    @Test
    void runningTheJobAgainChangesNothing() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        fraudClient.reset();

        assertEquals(1, job.run().count(RecheckOutcome.COMPLETED));
        assertEquals(0, job.run().total());

        assertEquals(1, journalEntries(reference));
        assertBalance(alice, "1000.00");
        assertEquals(1, events("transfer.completed", transferRow(reference)).size());
    }

    /** The every-minute schedule (§8.6) runs this job, under its own ShedLock. */
    @Test
    void theScheduledMethodRunsTheJob() throws Exception {
        fraudClient.setUnavailable();
        String reference = unavailableHold("2000.00");
        fraudClient.reset();

        scheduledJobs.recheckFraud();

        assertEquals("COMPLETED", transferRow(reference).get("status"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shedlock WHERE name = 'fraudRecheck'", Integer.class));
    }

    /** Sent while fraud is down (stub or WireMock): 2,000 or more → 202 ON_HOLD (FRAUD_UNAVAILABLE). */
    private String unavailableHold(String amount) throws Exception {
        JsonNode body = read(transfer(aliceId, key(), alice, bob, amount)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.holdReason").value("FRAUD_UNAVAILABLE")));
        return body.get("reference").asString();
    }
}

package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.fraud.FraudCheckResponse;
import com.bank.management.ledger.fraud.FraudDecision;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Task 1.22: what each fraud answer does (DESIGN §8.5 step 5). */
class TransferFraudOutcomeTest extends TransferTestSupport {
    @Test
    void reviewPutsTheTransferOnHoldFor48HoursAndMovesNoMoney() throws Exception {
        deposit(alice, "1000.00");
        fraudClient.setResponse(new FraudCheckResponse(FraudDecision.REVIEW, 72, List.of("NEW_PAYEE")));

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "800.00")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ON_HOLD"))
                .andExpect(jsonPath("$.holdReason").value("FRAUD_REVIEW"))
                .andExpect(jsonPath("$.holdExpiresAt").isNotEmpty())
                // The customer must not see how the fraud rules scored them.
                .andExpect(jsonPath("$.fraudScore").doesNotExist())
                .andExpect(jsonPath("$.fraudDecision").doesNotExist()));
        Map<String, Object> row = transferRow(body.get("reference").asText());

        assertEquals("ON_HOLD", row.get("status"));
        assertEquals("REVIEW", row.get("fraud_decision"));
        assertEquals(72, ((Number) row.get("fraud_score")).intValue());
        // The driver returns DATETIME columns as LocalDateTime; both are UTC, so they compare directly.
        assertEquals(Duration.ofHours(48), Duration.between(
                (LocalDateTime) row.get("created_at"),
                (LocalDateTime) row.get("hold_expires_at")));
        assertNull(row.get("journal_entry_id"));
        assertEquals(0, journalEntries(body.get("reference").asText()));
        assertBalance(alice, "1000.00");
        assertBalance(bob, "0.00");
        assertEquals("FRAUD_REVIEW", singleEvent("transfer.held", row).get("payload").get("holdReason").asText());
    }

    @Test
    void retryOfAHeldTransferGetsTheSame202AndNoSecondFraudCheck() throws Exception {
        fraudClient.setDecision(FraudDecision.REVIEW);
        String key = key();
        String first = text(transfer(aliceId, key, alice, bob, "100.00").andExpect(status().isAccepted()));

        // If the retry called the fraud service again, it would now get ALLOW and send the money.
        fraudClient.setDecision(FraudDecision.ALLOW);
        String second = text(transfer(aliceId, key, alice, bob, "100.00").andExpect(status().isAccepted()));

        assertEquals(first, second, "the retry must get exactly the first response, character for character");
        assertEquals(1, transfersFrom(alice));
        assertBalance(bob, "0.00");
    }

    @Test
    void blockRejectsTheTransferWith422AndMovesNoMoney() throws Exception {
        deposit(alice, "1000.00");
        fraudClient.setResponse(new FraudCheckResponse(FraudDecision.BLOCK, 95, List.of("MULE_ACCOUNT")));
        String key = key();

        transfer(aliceId, key, alice, bob, "800.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_REJECTED"));

        Map<String, Object> row = latestTransferFrom(alice);
        assertEquals("REJECTED", row.get("status"));
        assertEquals("BLOCK", row.get("fraud_decision"));
        assertEquals("TRANSFER_REJECTED", row.get("failure_code"));
        assertEquals(0, journalEntries((String) row.get("reference")));
        assertBalance(alice, "1000.00");
        assertBalance(bob, "0.00");
        JsonNode event = singleEvent("transfer.rejected", row);
        assertEquals(bob.getId(), event.get("payload").get("toAccountId").asLong());

        // A retry gets the same 422 and saves nothing new, even though fraud would now say ALLOW.
        fraudClient.setDecision(FraudDecision.ALLOW);
        transfer(aliceId, key, alice, bob, "800.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_REJECTED"));
        assertEquals(1, transfersFrom(alice));
        assertBalance(alice, "1000.00");
    }

    @Test
    void fraudDownAndSmallAmountGoesAheadAsUnchecked() throws Exception {
        deposit(alice, "3000.00");
        fraudClient.setUnavailable();

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "1999.99")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED")));

        Map<String, Object> row = transferRow(body.get("reference").asText());
        assertEquals("UNCHECKED", row.get("fraud_decision"));
        assertNull(row.get("fraud_score"));
        assertBalance(bob, "1999.99");
        assertEquals("UNCHECKED", singleEvent("transfer.completed", row)
                .get("payload").get("fraudDecision").asText());
    }

    @Test
    void fraudDownAndAmountOf2000OrMoreIsHeld() throws Exception {
        deposit(alice, "3000.00");
        fraudClient.setUnavailable();

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "2000.00")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ON_HOLD"))
                .andExpect(jsonPath("$.holdReason").value("FRAUD_UNAVAILABLE")));

        Map<String, Object> row = transferRow(body.get("reference").asText());
        assertEquals("UNCHECKED", row.get("fraud_decision"));
        assertBalance(alice, "3000.00");
        assertBalance(bob, "0.00");
        assertEquals("FRAUD_UNAVAILABLE", singleEvent("transfer.held", row)
                .get("payload").get("holdReason").asText());
    }

    @Test
    void heldTransfersStillCountTowardsTheDailyLimit() throws Exception {
        deposit(alice, "10000.00");
        fraudClient.setDecision(FraudDecision.REVIEW);
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isAccepted());
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isAccepted());

        // 4,000 is held. If both holds are later released, 5,500 would leave in one day.
        fraudClient.setDecision(FraudDecision.ALLOW);
        transfer(aliceId, key(), alice, bob, "1500.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DAILY_LIMIT_EXCEEDED"));
        transfer(aliceId, key(), alice, bob, "1000.00").andExpect(status().isCreated());
        assertBalance(alice, "9000.00");
    }

    @Test
    void theFraudServiceIsNotCalledForRequestsThatFailTheReadOnlyChecks() throws Exception {
        // Unavailable would mean "hold" for 2,000+; a 2,000.01 request must still fail on the limit
        // first, proving the checks (step 3) run before the fraud call (step 5).
        fraudClient.setUnavailable();
        transfer(aliceId, key(), alice, bob, "2000.01")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PER_TRANSFER_LIMIT_EXCEEDED"));
        assertTrue(transfersFrom(alice) == 0);
    }
}

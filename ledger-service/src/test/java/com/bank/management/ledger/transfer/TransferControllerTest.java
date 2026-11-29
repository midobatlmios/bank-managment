package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.account.LedgerAccount;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/** Task 1.21: the money transaction, with the fraud stub answering ALLOW (its default). */
class TransferControllerTest extends TransferTestSupport {
    @Test
    void successfulTransferMovesMoneyAndWritesEverythingInOneGo() throws Exception {
        deposit(alice, "1000.00");

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "800.00")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.amount").value(800.00))
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.completedAt").isNotEmpty()));
        String reference = body.get("reference").asText();

        assertBalance(alice, "200.00");
        assertBalance(bob, "800.00");

        // The journal entry: debit Alice, credit Bob, balance_after on both customer postings.
        List<Map<String, Object>> postings = jdbcTemplate.queryForList(
                """
                SELECT p.account_id, p.direction, p.amount, p.balance_after
                FROM postings p JOIN journal_entries e ON e.id = p.entry_id
                WHERE e.source = 'TRANSFER' AND e.source_ref = ?
                ORDER BY p.id
                """,
                reference);
        assertEquals(2, postings.size());
        assertEquals("DEBIT", postings.get(0).get("direction"));
        assertEquals(alice.getId(), ((Number) postings.get(0).get("account_id")).longValue());
        assertDecimal("200.00", postings.get(0).get("balance_after"));
        assertEquals("CREDIT", postings.get(1).get("direction"));
        assertDecimal("800.00", postings.get(1).get("balance_after"));

        Map<String, Object> row = transferRow(reference);
        assertEquals("COMPLETED", row.get("status"));
        assertEquals("ALLOW", row.get("fraud_decision"));
        assertEquals(aliceId, ((Number) row.get("user_id")).longValue());

        JsonNode event = singleEvent("transfer.completed", row);
        assertEquals(reference, event.get("payload").get("transferRef").asText());
        assertEquals(bobId, event.get("payload").get("toUserId").asLong());
        assertEquals("ALLOW", event.get("payload").get("fraudDecision").asText());
        assertEquals(1, idempotencyRecords(aliceId));
    }

    @Test
    void insufficientFundsFailsWith422SavesFailedAndMovesNoMoney() throws Exception {
        // Balance 0, overdraft 1,000: sending 1,500 would end at -1,500.
        String reference = failedTransfer(aliceId, alice, bob, "1500.00", "INSUFFICIENT_FUNDS");

        assertBalance(alice, "0.00");
        assertBalance(bob, "0.00");
        assertEquals(0, journalEntries(reference), "the rolled-back posting must leave no journal entry");
        assertEquals("INSUFFICIENT_FUNDS", singleEvent("transfer.failed", transferRow(reference))
                .get("payload").get("code").asText());
    }

    @Test
    void overdraftIsAllowedUpToTheLimit() throws Exception {
        transfer(aliceId, key(), alice, bob, "1000.00").andExpect(status().isCreated());

        assertBalance(alice, "-1000.00");
        assertBalance(bob, "1000.00");
    }

    @Test
    void dailyLimitCountsTodaysCompletedTransfers() throws Exception {
        deposit(alice, "10000.00");

        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
        // 4,000 used: 1,500 more would make 5,500 > 5,000.
        String failedReference = failedTransfer(aliceId, alice, bob, "1500.00", "DAILY_LIMIT_EXCEEDED");
        // A FAILED transfer doesn't use up the limit, so exactly 1,000 more (= 5,000) still works.
        transfer(aliceId, key(), alice, bob, "1000.00").andExpect(status().isCreated());

        assertBalance(alice, "5000.00");
        assertBalance(bob, "5000.00");
        assertEquals(0, journalEntries(failedReference));
    }

    @Test
    void transfersFromYesterdayDoNotCountTowardsToday() throws Exception {
        deposit(alice, "10000.00");
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
        // Move both into yesterday (Casablanca time is at most 1 hour from UTC, so 2 days back is safe).
        jdbcTemplate.update(
                "UPDATE transfers SET created_at = ? WHERE from_account_id = ?",
                Timestamp.from(Instant.now().minusSeconds(2 * 24 * 3600)),
                alice.getId());

        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
    }

    @Test
    void frozenSourceCannotSendButFrozenDestinationCanReceive() throws Exception {
        deposit(alice, "1000.00");
        deposit(bob, "1000.00");
        freeze(alice);

        // Alice is frozen: she can't send...
        String reference = failedTransfer(aliceId, alice, bob, "100.00", "ACCOUNT_FROZEN");
        assertEquals(0, journalEntries(reference));

        // ...but she can still receive (§5.3: a freeze blocks outgoing money only).
        transfer(bobId, key(), bob, alice, "100.00").andExpect(status().isCreated());
        assertBalance(alice, "1100.00");
        assertBalance(bob, "900.00");
    }

    @Test
    void retryWithTheSameKeyReturnsTheSameResponseAndMovesMoneyOnce() throws Exception {
        deposit(alice, "1000.00");
        String key = key();

        String first = text(transfer(aliceId, key, alice, bob, "300.00").andExpect(status().isCreated()));
        String second = text(transfer(aliceId, key, alice, bob, "300.00").andExpect(status().isCreated()));

        assertEquals(first, second, "the retry must get exactly the first response, character for character");
        assertBalance(alice, "700.00");
        assertEquals(1, transfersFrom(alice));
    }

    @Test
    void retryOfAFailedTransferReturnsTheSameErrorAndSavesNoSecondRow() throws Exception {
        String key = key();
        transfer(aliceId, key, alice, bob, "1500.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        // Even if money arrives in between, the same key keeps the same answer (§5.1 point 4).
        deposit(alice, "5000.00");
        transfer(aliceId, key, alice, bob, "1500.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transfers WHERE from_account_id = ? AND status = 'FAILED'",
                Integer.class,
                alice.getId()));
        assertBalance(alice, "5000.00");
    }

    @Test
    void sameKeyWithADifferentBodyIsRejected() throws Exception {
        deposit(alice, "1000.00");
        String key = key();
        transfer(aliceId, key, alice, bob, "300.00").andExpect(status().isCreated());

        transfer(aliceId, key, alice, bob, "301.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertBalance(alice, "700.00");
    }

    @Test
    void missingOrShortIdempotencyKeyIsRejectedBeforeAnythingHappens() throws Exception {
        mockMvc.perform(post("/api/transfers")
                        .with(asCustomer(aliceId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(alice, bob, "10.00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        transfer(aliceId, "short", alice, bob, "10.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertEquals(0, idempotencyRecords(aliceId));
    }

    @Test
    void preCheckFailuresReachTheClientWithTheirCodes() throws Exception {
        transfer(aliceId, key(), alice, alice, "10.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SAME_ACCOUNT"));
        transfer(aliceId, key(), alice, bob, "2000.01")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PER_TRANSFER_LIMIT_EXCEEDED"));
        // Bob can't send from Alice's account: 404, not 403.
        transfer(bobId, key(), alice, bob, "10.00")
                .andExpect(status().isNotFound());
        // They create no transfer row and no idempotency record (§5.1 point 4).
        assertEquals(0, transfersFrom(alice));
        assertEquals(0, idempotencyRecords(aliceId));
    }

    @Test
    void invalidBodyIsRejectedWith400() throws Exception {
        transfer(aliceId, key(), alice, bob, "10.001")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("amount"));
    }

    @Test
    void onlyCustomersCanSendTransfers() throws Exception {
        mockMvc.perform(post("/api/transfers")
                        .with(asEmployee(7))
                        .header("Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(alice, bob, "10.00")))
                .andExpect(status().isForbidden());
    }

    /** Sends a transfer that must fail with {@code code}, and returns its FAILED row's reference. */
    private String failedTransfer(long userId, LedgerAccount from, LedgerAccount to, String amount, String code)
            throws Exception {
        transfer(userId, key(), from, to, amount)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(code));
        Map<String, Object> row = latestTransferFrom(from);
        assertEquals("FAILED", row.get("status"));
        assertEquals(code, row.get("failure_code"));
        assertNull(row.get("journal_entry_id"));
        return (String) row.get("reference");
    }
}

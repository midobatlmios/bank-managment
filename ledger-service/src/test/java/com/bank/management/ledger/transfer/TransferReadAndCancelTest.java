package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.fraud.FraudDecision;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/** Task 1.22: cancel, and the read endpoints (DESIGN §8.3 Transfers). */
class TransferReadAndCancelTest extends TransferTestSupport {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");

    // ---- cancel ----

    @Test
    void ownerCanCancelAHeldTransferAndItStopsCountingTowardsTheDailyLimit() throws Exception {
        deposit(alice, "10000.00");
        fraudClient.setDecision(FraudDecision.REVIEW);
        long heldId = idOf(transfer(aliceId, key(), alice, bob, "2000.00"));
        transfer(aliceId, key(), alice, bob, "2000.00");
        fraudClient.reset();

        cancel(aliceId, heldId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.failureCode").value("CANCELLED"));

        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT * FROM transfers WHERE id = ?", heldId);
        assertEquals("CANCELLED", row.get("status"));
        assertEquals(1L, ((Number) row.get("version")).longValue(), "a status change bumps @Version");
        // §8.8: a cancel is published as transfer.failed with code CANCELLED, carrying the new version.
        JsonNode event = singleEvent("transfer.failed", row);
        assertEquals("CANCELLED", event.get("payload").get("code").asText());
        assertEquals(1L, event.get("aggregateVersion").asLong());

        // Only the other hold (2,000) still counts, so 3,000 more fits under 5,000.
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isCreated());
        transfer(aliceId, key(), alice, bob, "1000.00").andExpect(status().isCreated());
        assertBalance(bob, "3000.00");
    }

    @Test
    void onlyHeldTransfersCanBeCancelled() throws Exception {
        fraudClient.setDecision(FraudDecision.REVIEW);
        long heldId = idOf(transfer(aliceId, key(), alice, bob, "100.00"));
        fraudClient.reset();
        long completedId = idOf(transfer(aliceId, key(), alice, bob, "100.00"));

        cancel(aliceId, completedId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));

        cancel(aliceId, heldId).andExpect(status().isOk());
        // Cancelling twice: the second time it is no longer on hold.
        cancel(aliceId, heldId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
        assertEquals(1, events("transfer.failed", Map.of("id", heldId)).size());
    }

    @Test
    void someoneElsesTransferCannotBeCancelled() throws Exception {
        fraudClient.setDecision(FraudDecision.REVIEW);
        long heldId = idOf(transfer(aliceId, key(), alice, bob, "100.00"));

        cancel(bobId, heldId).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/transfers/{id}/cancel", heldId).with(asEmployee(7)))
                .andExpect(status().isForbidden());
        assertEquals("ON_HOLD", jdbcTemplate.queryForObject(
                "SELECT status FROM transfers WHERE id = ?", String.class, heldId));
    }

    // ---- GET /api/transfers/{id} ----

    @Test
    void ownerAndStaffCanReadATransferButOtherCustomersGet404() throws Exception {
        long id = idOf(transfer(aliceId, key(), alice, bob, "100.00"));

        mockMvc.perform(get("/api/transfers/{id}", id).with(asCustomer(aliceId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mockMvc.perform(get("/api/transfers/{id}", id).with(asEmployee(7)))
                .andExpect(status().isOk());
        // Bob received the money, but the transfer is Alice's: 404, same as a missing id (§6.4).
        mockMvc.perform(get("/api/transfers/{id}", id).with(asCustomer(bobId)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/transfers/{id}", Long.MAX_VALUE).with(asCustomer(aliceId)))
                .andExpect(status().isNotFound());
    }

    // ---- GET /api/transfers/by-reference/{reference} (task 7B.12) ----

    @Test
    void ownerAndStaffCanReadATransferByItsReferenceButOtherCustomersGetTheSame404AsForAnUnknownOne() throws Exception {
        long id = idOf(transfer(aliceId, key(), alice, bob, "100.00"));
        String reference = jdbcTemplate.queryForObject("SELECT reference FROM transfers WHERE id = ?", String.class, id);

        mockMvc.perform(get("/api/transfers/by-reference/{reference}", reference).with(asCustomer(aliceId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.reference").value(reference));
        mockMvc.perform(get("/api/transfers/by-reference/{reference}", reference).with(asEmployee(7)))
                .andExpect(status().isOk());

        // The same words both times, so the answer doesn't tell Bob that the reference exists (§6.4).
        for (String hidden : new String[] {reference, "00000000-0000-0000-0000-000000000000"}) {
            mockMvc.perform(get("/api/transfers/by-reference/{reference}", hidden).with(asCustomer(bobId)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.message").value("Transfer not found"));
        }
    }

    // ---- GET /api/transfers/my ----

    @Test
    void myTransfersShowsOnlyMineNewestFirstWithPagingAndFilters() throws Exception {
        long first = idOf(transfer(aliceId, key(), alice, bob, "10.00"));
        long second = idOf(transfer(aliceId, key(), alice, bob, "20.00"));
        fraudClient.setDecision(FraudDecision.REVIEW);
        long third = idOf(transfer(aliceId, key(), alice, bob, "30.00"));
        fraudClient.reset();
        transfer(bobId, key(), bob, alice, "5.00");

        mockMvc.perform(get("/api/transfers/my").with(asCustomer(aliceId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content[0].id").value(third))
                .andExpect(jsonPath("$.content[1].id").value(second))
                .andExpect(jsonPath("$.content[2].id").value(first));

        mockMvc.perform(get("/api/transfers/my").param("size", "2").param("page", "1").with(asCustomer(aliceId)))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(first));

        mockMvc.perform(get("/api/transfers/my").param("status", "ON_HOLD").with(asCustomer(aliceId)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(third));

        LocalDate today = LocalDate.now(CASABLANCA);
        mockMvc.perform(get("/api/transfers/my")
                        .param("from", today.toString())
                        .param("to", today.toString())
                        .with(asCustomer(aliceId)))
                .andExpect(jsonPath("$.totalElements").value(3));
        mockMvc.perform(get("/api/transfers/my")
                        .param("from", today.plusDays(1).toString())
                        .with(asCustomer(aliceId)))
                .andExpect(jsonPath("$.totalElements").value(0));

        // Bob sent one transfer; Alice's three are not his.
        mockMvc.perform(get("/api/transfers/my").with(asCustomer(bobId)))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void myTransfersRejectsBadParameters() throws Exception {
        LocalDate today = LocalDate.now(CASABLANCA);
        mockMvc.perform(get("/api/transfers/my")
                        .param("from", today.toString())
                        .param("to", today.minusDays(1).toString())
                        .with(asCustomer(aliceId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mockMvc.perform(get("/api/transfers/my").param("size", "500").with(asCustomer(aliceId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ---- POST /api/transfers/search ----

    @Test
    void staffCanSearchByAccountUserAndStatus() throws Exception {
        transfer(aliceId, key(), alice, bob, "10.00");
        fraudClient.setDecision(FraudDecision.REVIEW);
        long held = idOf(transfer(aliceId, key(), alice, bob, "20.00"));
        fraudClient.reset();
        transfer(bobId, key(), bob, alice, "5.00");

        // By account: money in AND out of Bob's account.
        search(asEmployee(7), Map.of("accountId", bob.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3));
        search(asAdmin(1), Map.of("userId", aliceId, "status", "ON_HOLD"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(held));
    }

    @Test
    void customersCannotSearch() throws Exception {
        search(asCustomer(aliceId), Map.of("userId", bobId)).andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private long idOf(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return read(actions).get("id").asLong();
    }

    private org.springframework.test.web.servlet.ResultActions cancel(long userId, long transferId)
            throws Exception {
        return mockMvc.perform(post("/api/transfers/{id}/cancel", transferId).with(asCustomer(userId)));
    }

    private org.springframework.test.web.servlet.ResultActions search(
            org.springframework.test.web.servlet.request.RequestPostProcessor who,
            Map<String, Object> filters) throws Exception {
        return mockMvc.perform(post("/api/transfers/search")
                .with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(filters)));
    }
}

package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.ErrorBodyAssert.assertErrorBody;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.fraud.FraudDecision;
import java.util.List;
import java.util.function.LongFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * "404 for others" (DESIGN §12): a customer asking for another customer's account or transfer
 * gets exactly the answer they would get for an id that doesn't exist.
 *
 * <p>Why 404 and not 403: a 403 would say "this id exists, it's just not yours", which lets
 * anyone discover which ids are real by trying them one by one. With 404 both cases look the
 * same, so the test compares Eve's answer with the answer for a missing id, message included.
 *
 * <p>Alice owns an account with money and a transfer that is ON_HOLD (so even "cancel" would
 * succeed for her). Eve is another logged-in customer and must not see or change any of it.
 */
class OtherUsersResourcesTest extends TransferTestSupport {
    private static final long MISSING = 999_999L;

    private long eveId;
    private long heldTransferId;

    /** An owner-only endpoint, built for any id: Alice's real one or a missing one. */
    private record OwnerEndpoint(String name, boolean onTransfer, LongFunction<MockHttpServletRequestBuilder> request) {
    }

    private static final List<OwnerEndpoint> OWNER_ENDPOINTS = List.of(
            new OwnerEndpoint("GET account", false, id -> get("/api/accounts/{id}", id)),
            new OwnerEndpoint("POST account close", false, id -> post("/api/accounts/{id}/close", id)),
            new OwnerEndpoint("GET statement", false, id -> get("/api/accounts/{id}/statement", id)),
            new OwnerEndpoint("GET statement export", false, id -> get("/api/accounts/{id}/statement/export", id)
                    .param("from", "2026-01-01").param("to", "2026-01-31")),
            new OwnerEndpoint("GET transfer", true, id -> get("/api/transfers/{id}", id)),
            new OwnerEndpoint("POST transfer cancel", true, id -> post("/api/transfers/{id}/cancel", id)));

    private long aliceIdFor(OwnerEndpoint endpoint) {
        return endpoint.onTransfer() ? heldTransferId : alice.getId();
    }

    @BeforeEach
    void aliceHasMoneyAndAHeldTransfer() throws Exception {
        eveId = bobId + 1;
        deposit(alice, "1000.00");
        fraudClient.setDecision(FraudDecision.REVIEW);
        heldTransferId = read(transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isAccepted()))
                .get("id").asLong();
        assertEquals("ON_HOLD", transferStatus());
    }

    @Test
    void anotherCustomerGetsTheSame404AsForAMissingId() throws Exception {
        for (OwnerEndpoint endpoint : OWNER_ENDPOINTS) {
            MvcResult others = mockMvc.perform(endpoint.request().apply(aliceIdFor(endpoint)).with(asCustomer(eveId)))
                    .andReturn();
            MvcResult missing = mockMvc.perform(endpoint.request().apply(MISSING).with(asCustomer(eveId)))
                    .andReturn();

            String path = others.getRequest().getRequestURI();
            JsonNode othersBody = assertErrorBody(others, 404, "NOT_FOUND", path);
            JsonNode missingBody = assertErrorBody(missing, 404, "NOT_FOUND", missing.getRequest().getRequestURI());
            assertEquals(missingBody.get("message"), othersBody.get("message"),
                    endpoint.name() + ": the message must not reveal that the id exists");
        }
    }

    @Test
    void nothingChangedForAlice() throws Exception {
        for (OwnerEndpoint endpoint : OWNER_ENDPOINTS) {
            mockMvc.perform(endpoint.request().apply(aliceIdFor(endpoint)).with(asCustomer(eveId)));
        }

        assertEquals("ACTIVE", jdbcTemplate.queryForObject(
                "SELECT status FROM ledger_accounts WHERE id = ?", String.class, alice.getId()));
        assertEquals("ON_HOLD", transferStatus());
        // And Alice herself still sees both.
        mockMvc.perform(get("/api/accounts/{id}", alice.getId()).with(asCustomer(aliceId)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/transfers/{id}", heldTransferId).with(asCustomer(aliceId)))
                .andExpect(status().isOk());
    }

    @Test
    void myListsShowOnlyMyOwnThings() throws Exception {
        mockMvc.perform(get("/api/accounts/my").with(asCustomer(eveId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/transfers/my").with(asCustomer(eveId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    private String transferStatus() {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM transfers WHERE id = ?", String.class, heldTransferId);
    }
}

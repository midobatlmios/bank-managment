package com.bank.management.ledger.cash;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.test.TestAccounts;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CashControllerTest {
    private static final long CASHIER_ID = 7L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void depositPostsAgainstCashVaultAndSameKeyDoesNotPostTwice() throws Exception {
        long accountId = openCurrentAccount();
        String key = newIdempotencyKey();

        MvcResult first = postCash(
                        "/api/cash/deposits",
                        key,
                        accountId,
                        "125.50")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("DEPOSIT"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andReturn();
        String reference = objectMapper.readTree(first.getResponse().getContentAsString())
                .get("reference")
                .asText();

        MvcResult replay = postCash(
                        "/api/cash/deposits",
                        key,
                        accountId,
                        "125.50")
                .andExpect(status().isCreated())
                .andReturn();

        assertEquals(
                reference,
                objectMapper.readTree(replay.getResponse().getContentAsString())
                        .get("reference")
                        .asText());
        // Character for character, so "125.50" can't quietly come back as "125.5" (§5.1).
        assertEquals(first.getResponse().getContentAsString(), replay.getResponse().getContentAsString());
        assertEquals(0, balance(accountId).compareTo(new BigDecimal("125.50")));
        assertEquals(1, count("SELECT COUNT(*) FROM cash_operations WHERE reference = ?", reference));
        assertEquals(2, count(
                """
                SELECT COUNT(*) FROM postings p
                JOIN journal_entries j ON j.id = p.entry_id
                WHERE j.source = 'CASH_DESK' AND j.source_ref = ?
                """,
                reference));
        assertEquals(1, count(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_type = 'cash_operation' AND aggregate_id = ?
                """,
                reference));

        postCash("/api/cash/deposits", key, accountId, "126.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertEquals(0, balance(accountId).compareTo(new BigDecimal("125.50")));
        assertEquals(1, count("SELECT COUNT(*) FROM cash_operations WHERE reference = ?", reference));
    }

    @Test
    void withdrawalOverdraftFailureIsSavedAndReplayed() throws Exception {
        long accountId = openCurrentAccount();
        String key = newIdempotencyKey();

        postCash("/api/cash/withdrawals", key, accountId, "1000.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        postCash("/api/cash/withdrawals", key, accountId, "1000.01")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        assertEquals(0, balance(accountId).compareTo(BigDecimal.ZERO));
        assertEquals(1, count(
                "SELECT COUNT(*) FROM cash_operations WHERE account_id = ? AND status = 'FAILED'",
                accountId));
        String reference = referenceForAccount(accountId);
        assertEquals(0, count(
                """
                SELECT COUNT(*) FROM postings p
                JOIN journal_entries j ON j.id = p.entry_id
                WHERE j.source = 'CASH_DESK' AND j.source_ref = ?
                """,
                reference));
        assertEquals(0, count(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_type = 'cash_operation' AND aggregate_id = ?
                """,
                reference));
    }

    @Test
    void frozenWithdrawalIsSavedAsFailed() throws Exception {
        long accountId = openCurrentAccount();
        String key = newIdempotencyKey();
        jdbcTemplate.update(
                """
                INSERT INTO account_freezes (account_id, type, reason, created_at)
                VALUES (?, 'MANUAL', 'Cash desk test', UTC_TIMESTAMP(6))
                """,
                accountId);

        postCash("/api/cash/withdrawals", key, accountId, "10.00")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("ACCOUNT_FROZEN"));

        assertEquals(1, count(
                "SELECT COUNT(*) FROM cash_operations WHERE account_id = ? AND failure_code = 'ACCOUNT_FROZEN'",
                accountId));
        assertEquals(0, balance(accountId).compareTo(BigDecimal.ZERO));
    }

    @Test
    void largeCashOperationWaitsForApprovalWithoutPosting() throws Exception {
        long accountId = openCurrentAccount();
        String key = newIdempotencyKey();

        postCash("/api/cash/deposits", key, accountId, "50000.00")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.journalEntryId").doesNotExist());

        assertEquals(0, balance(accountId).compareTo(BigDecimal.ZERO));
        assertEquals(1, count(
                "SELECT COUNT(*) FROM cash_operations WHERE account_id = ? AND status = 'PENDING_APPROVAL'",
                accountId));
        // No money moved, so no cash.completed; only the request for a second person (task 4.13).
        assertEquals(0, count(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_type = 'cash_operation' AND aggregate_id = ? AND event_type = 'cash.completed'
                """,
                referenceForAccount(accountId)));
        assertEquals(1, count(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_type = 'cash_operation' AND aggregate_id = ?
                  AND event_type = 'cash.approval-requested'
                """,
                referenceForAccount(accountId)));
    }

    @Test
    void cashEndpointsRequireEmployeeAndAnIdempotencyKey() throws Exception {
        long accountId = openCurrentAccount();

        mockMvc.perform(post("/api/cash/deposits")
                        .with(asCustomer(15))
                        .header("Idempotency-Key", newIdempotencyKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody(accountId, "10.00")))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/cash/deposits")
                        .with(asEmployee(CASHIER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody(accountId, "10.00")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private ResultActions postCash(
            String path,
            String idempotencyKey,
            long accountId,
            String amount) throws Exception {
        return mockMvc.perform(post(path)
                .with(asEmployee(CASHIER_ID))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestBody(accountId, amount)));
    }

    private String requestBody(long accountId, String amount) {
        return """
                {"accountId":%d,"amount":%s}
                """.formatted(accountId, amount);
    }

    private long openCurrentAccount() {
        return testAccounts.aCustomerAccount().named("Cash desk test").create().getId();
    }

    private String newIdempotencyKey() {
        return UUID.randomUUID().toString();
    }

    private BigDecimal balance(long accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?",
                BigDecimal.class,
                accountId);
    }

    private String referenceForAccount(long accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT reference FROM cash_operations WHERE account_id = ?",
                String.class,
                accountId);
    }

    private int count(String sql, Object... parameters) {
        return jdbcTemplate.queryForObject(sql, Integer.class, parameters);
    }
}

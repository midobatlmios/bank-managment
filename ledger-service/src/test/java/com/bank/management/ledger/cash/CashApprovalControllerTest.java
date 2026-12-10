package com.bank.management.ledger.cash;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CashApprovalControllerTest {
    private static final long REQUESTER_ID = 7L;
    private static final long APPROVER_ID = 8L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private CashOperationRepository operationRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void requesterCannotApproveOrRejectAndAnotherEmployeeCanApproveOnce() throws Exception {
        long accountId = openCurrentAccount();
        CashOperationResponse pending = createPending(accountId, CashOperationType.DEPOSIT, "50000.00");

        mockMvc.perform(get("/api/cash/operations")
                        .param("status", "PENDING_APPROVAL")
                        .with(asEmployee(APPROVER_ID)))
                .andExpect(status().isOk())
                // Other tests in this class may have left operations too: look for ours by id.
                .andExpect(jsonPath("$[?(@.id == %d)]", pending.id()).exists());

        mockMvc.perform(post("/api/cash/operations/{id}/approve", pending.id())
                        .with(asEmployee(REQUESTER_ID))
                        .header("Idempotency-Key", newIdempotencyKey(REQUESTER_ID))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(post("/api/cash/operations/{id}/reject", pending.id())
                        .with(asEmployee(REQUESTER_ID))
                        .header("Idempotency-Key", newIdempotencyKey(REQUESTER_ID))
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        String approvalKey = newIdempotencyKey(APPROVER_ID);
        ResultActions approval = mockMvc.perform(post("/api/cash/operations/{id}/approve", pending.id())
                .with(asEmployee(APPROVER_ID))
                .header("Idempotency-Key", approvalKey)
                .contentType(MediaType.APPLICATION_JSON));
        MvcResult approved = approval.andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.approvedBy").value(APPROVER_ID))
                .andReturn();

        mockMvc.perform(post("/api/cash/operations/{id}/approve", pending.id())
                        .with(asEmployee(APPROVER_ID))
                        .header("Idempotency-Key", approvalKey)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        CashOperation operation = operationRepository.findById(pending.id()).orElseThrow();
        assertEquals(CashOperationStatus.COMPLETED, operation.getStatus());
        assertEquals(APPROVER_ID, operation.getApprovedBy());
        assertEquals(0, balance(accountId).compareTo(new BigDecimal("50000.00")));
        assertEquals(2, count(
                """
                SELECT COUNT(*) FROM postings p
                JOIN journal_entries j ON j.id = p.entry_id
                WHERE j.source = 'CASH_DESK' AND j.source_ref = ?
                """,
                operation.getReference()));
        assertEquals(1, count(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_type = 'cash_operation'
                  AND aggregate_id = ?
                  AND event_type = 'cash.completed'
                """,
                operation.getReference()));
        assertEquals(
                operation.getReference(),
                objectMapper.readTree(approved.getResponse().getContentAsString())
                        .get("reference")
                        .asText());
    }

    @Test
    void rejectionChangesStatusWithoutPostingMoney() throws Exception {
        long accountId = openCurrentAccount();
        CashOperationResponse pending = createPending(accountId, CashOperationType.DEPOSIT, "50000.00");
        String rejectionKey = newIdempotencyKey(APPROVER_ID);

        mockMvc.perform(post("/api/cash/operations/{id}/reject", pending.id())
                        .with(asEmployee(APPROVER_ID))
                        .header("Idempotency-Key", rejectionKey)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        mockMvc.perform(post("/api/cash/operations/{id}/reject", pending.id())
                        .with(asEmployee(APPROVER_ID))
                        .header("Idempotency-Key", rejectionKey)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        CashOperation operation = operationRepository.findById(pending.id()).orElseThrow();
        assertEquals(CashOperationStatus.REJECTED, operation.getStatus());
        assertEquals(0, balance(accountId).compareTo(BigDecimal.ZERO));
        assertEquals(0, count(
                """
                SELECT COUNT(*) FROM postings p
                JOIN journal_entries j ON j.id = p.entry_id
                WHERE j.source = 'CASH_DESK' AND j.source_ref = ?
                """,
                operation.getReference()));
        // Rejected: no money moved, so no cash.completed (only the earlier cash.approval-requested).
        assertEquals(0, count(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE aggregate_type = 'cash_operation' AND aggregate_id = ? AND event_type = 'cash.completed'
                """,
                operation.getReference()));
    }

    @Test
    void failedApprovalIsSavedWithoutPosting() throws Exception {
        long accountId = openCurrentAccount();
        CashOperationResponse pending = createPending(accountId, CashOperationType.WITHDRAWAL, "50000.00");
        String approvalKey = newIdempotencyKey(APPROVER_ID);

        mockMvc.perform(post("/api/cash/operations/{id}/approve", pending.id())
                        .with(asEmployee(APPROVER_ID))
                        .header("Idempotency-Key", approvalKey)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        mockMvc.perform(post("/api/cash/operations/{id}/approve", pending.id())
                        .with(asEmployee(APPROVER_ID))
                        .header("Idempotency-Key", approvalKey)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        CashOperation operation = operationRepository.findById(pending.id()).orElseThrow();
        assertEquals(CashOperationStatus.FAILED, operation.getStatus());
        assertEquals("INSUFFICIENT_FUNDS", operation.getFailureCode());
        assertEquals(0, balance(accountId).compareTo(BigDecimal.ZERO));
        assertEquals(0, count(
                """
                SELECT COUNT(*) FROM postings p
                JOIN journal_entries j ON j.id = p.entry_id
                WHERE j.source = 'CASH_DESK' AND j.source_ref = ?
                """,
                operation.getReference()));
    }

    private CashOperationResponse createPending(
            long accountId,
            CashOperationType type,
            String amount) throws Exception {
        String key = newIdempotencyKey(REQUESTER_ID);
        String path = type == CashOperationType.DEPOSIT
                ? "/api/cash/deposits"
                : "/api/cash/withdrawals";
        MvcResult result = mockMvc.perform(post(path)
                        .with(asEmployee(REQUESTER_ID))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":%d,"amount":%s}
                                """.formatted(accountId, amount)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), CashOperationResponse.class);
    }

    private long openCurrentAccount() {
        return testAccounts.aCustomerAccount().named("Cash approval test").create().getId();
    }

    private String newIdempotencyKey(long userId) {
        return UUID.randomUUID().toString();
    }

    private BigDecimal balance(long accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?",
                BigDecimal.class,
                accountId);
    }

    private int count(String sql, Object... parameters) {
        return jdbcTemplate.queryForObject(sql, Integer.class, parameters);
    }

}

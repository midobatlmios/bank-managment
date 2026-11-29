package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 1.25. Each operation is one transaction with no "rollback then save" step, so a
 * rolled-back test is enough. CURRENT product defaults: daily 5,000, per-transfer 2,000, overdraft 1,000.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AccountLimitsAndCloseTest {
    private static final long OWNER = 15;
    private static final long OTHER_CUSTOMER = 16;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private PostingService postingService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private LedgerAccount account;
    private LedgerAccount otherAccount;
    private long vaultId;

    @BeforeEach
    void createAccounts() {
        account = createAccount(OWNER);
        otherAccount = createAccount(OTHER_CUSTOMER);
        vaultId = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
    }

    // ---- PUT /limits ----

    @Test
    void adminChangesAllThreeLimitsAndTheChangeIsAuditedWithOldAndNewValues() throws Exception {
        changeLimits(asAdmin(1), "8000.00", "3000.00", "500.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyTransferLimit").value(8000.00))
                .andExpect(jsonPath("$.perTransferLimit").value(3000.00))
                .andExpect(jsonPath("$.overdraftLimit").value(500.00));

        JsonNode details = objectMapper.readTree(jdbcTemplate.queryForObject(
                "SELECT details FROM audit_log WHERE action = 'ACCOUNT_LIMITS_CHANGED' AND target_id = ?",
                String.class,
                account.getId().toString()));
        assertEquals(0, new BigDecimal("2000.00").compareTo(details.get("old").get("perTransferLimit").decimalValue()));
        assertEquals(0, new BigDecimal("3000.00").compareTo(details.get("new").get("perTransferLimit").decimalValue()));
        assertEquals(0, new BigDecimal("1000.00").compareTo(details.get("old").get("overdraftLimit").decimalValue()));
    }

    @Test
    void onlyAnAdminCanChangeLimits() throws Exception {
        changeLimits(asEmployee(7), "8000.00", "3000.00", "500.00").andExpect(status().isForbidden());
        changeLimits(asCustomer(OWNER), "8000.00", "3000.00", "500.00").andExpect(status().isForbidden());
    }

    @Test
    void perTransferLimitCannotExceedTheDailyLimit() throws Exception {
        changeLimits(asAdmin(1), "1000.00", "1000.01", "0.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void limitsMustBeZeroOrMoreWithAtMostTwoDecimals() throws Exception {
        changeLimits(asAdmin(1), "1000.00", "500.00", "-1.00")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("overdraftLimit"));
        changeLimits(asAdmin(1), "1000.001", "500.00", "0.00")
                .andExpect(status().isBadRequest());
    }

    @Test
    void loweringTheOverdraftBelowANegativeBalanceIsAllowedAndOnlyBlocksFurtherDebits() throws Exception {
        move(account.getId(), vaultId, "800.00");           // balance -800, overdraft 1,000
        changeLimits(asAdmin(1), "5000.00", "2000.00", "500.00")
                .andExpect(status().isOk())                 // allowed although -800 < -500 (§8.4)
                .andExpect(jsonPath("$.balance").value(-800.00));

        BusinessException refused = assertThrows(
                BusinessException.class,
                () -> move(account.getId(), vaultId, "0.01"));
        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, refused.getErrorCode());

        move(vaultId, account.getId(), "500.00");           // money in still works: -300
        move(account.getId(), vaultId, "200.00");           // and now -500 is reached exactly
        assertBalance("-500.00");
    }

    @Test
    void limitsOfAClosedAccountCannotBeChanged() throws Exception {
        close(asCustomer(OWNER)).andExpect(status().isOk());

        changeLimits(asAdmin(1), "8000.00", "3000.00", "500.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
    }

    // ---- POST /close: success ----

    @Test
    void ownerClosesAnAccountWithZeroBalanceAndAnEventIsWritten() throws Exception {
        move(vaultId, account.getId(), "100.00");
        move(account.getId(), vaultId, "100.00");           // had activity, back to exactly 0

        close(asCustomer(OWNER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closedAt").isNotEmpty());

        List<String> events = jdbcTemplate.queryForList(
                """
                SELECT payload FROM outbox_events
                WHERE event_type = 'account.closed' AND aggregate_type = 'account' AND aggregate_id = ?
                """,
                String.class,
                account.getId().toString());
        assertEquals(1, events.size());
        JsonNode event = objectMapper.readTree(events.get(0));
        assertEquals(OWNER, event.get("payload").get("userId").asLong());
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE action = 'ACCOUNT_CLOSED' AND target_id = ?",
                Integer.class,
                account.getId().toString()));
        // Nothing is deleted: the account and its history are still there.
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM postings WHERE account_id = ?", Integer.class, account.getId()));
    }

    @Test
    void aClosedAccountRefusesMoneyAndDisappearsFromTheLookup() throws Exception {
        close(asCustomer(OWNER)).andExpect(status().isOk());
        entityManager.clear();

        BusinessException refused = assertThrows(
                BusinessException.class,
                () -> move(vaultId, account.getId(), "1.00"));
        assertEquals(ErrorCode.ACCOUNT_CLOSED, refused.getErrorCode());
        mockMvc.perform(get("/api/accounts/lookup")
                        .param("number", account.getAccountNumber())
                        .with(asCustomer(OTHER_CUSTOMER)))
                .andExpect(status().isNotFound());
    }

    @Test
    void anEmployeeCanCloseACustomersAccount() throws Exception {
        close(asEmployee(7)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
    }

    // ---- POST /close: each refusal reason ----

    @Test
    void positiveBalanceBlocksClosing() throws Exception {
        move(vaultId, account.getId(), "0.01");
        assertRefused("balance must be exactly 0");
    }

    @Test
    void negativeBalanceBlocksClosing() throws Exception {
        move(account.getId(), vaultId, "0.01");
        assertRefused("balance must be exactly 0");
    }

    @Test
    void outgoingHeldTransferBlocksClosing() throws Exception {
        insertHeldTransfer(account, otherAccount);
        assertRefused("on hold");
    }

    @Test
    void incomingHeldTransferBlocksClosing() throws Exception {
        // When released it would credit a CLOSED account and fail, so refuse the close now.
        insertHeldTransfer(otherAccount, account);
        assertRefused("on hold");
    }

    @Test
    void cashOperationWaitingForApprovalBlocksClosing() throws Exception {
        jdbcTemplate.update(
                """
                INSERT INTO cash_operations (reference, type, account_id, amount, currency, status,
                                             requested_by, created_at, updated_at)
                VALUES (?, 'DEPOSIT', ?, 60000.00, 'MAD', 'PENDING_APPROVAL', 7, ?, ?)
                """,
                UUID.randomUUID().toString(), account.getId(), now(), now());
        assertRefused("waiting for approval");
    }

    @Test
    void alreadyClosedAccountCannotBeClosedAgain() throws Exception {
        close(asCustomer(OWNER)).andExpect(status().isOk());
        assertRefused("already closed");
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'account.closed' AND aggregate_id = ?",
                Integer.class,
                account.getId().toString()));
    }

    @Test
    void someoneElsesAccountIsNotFoundAndAdminsDoNotCloseAccounts() throws Exception {
        close(asCustomer(OTHER_CUSTOMER)).andExpect(status().isNotFound());
        close(asAdmin(1)).andExpect(status().isForbidden());
        entityManager.clear();
        assertEquals(AccountStatus.ACTIVE, accountRepository.findById(account.getId()).orElseThrow().getStatus());
    }

    // ---- helpers ----

    private void assertRefused(String reasonFragment) throws Exception {
        close(asCustomer(OWNER))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"))
                .andExpect(jsonPath("$.message").value(containsString(reasonFragment)));
    }

    private ResultActions close(org.springframework.test.web.servlet.request.RequestPostProcessor who)
            throws Exception {
        return mockMvc.perform(post("/api/accounts/{id}/close", account.getId()).with(who));
    }

    private ResultActions changeLimits(
            org.springframework.test.web.servlet.request.RequestPostProcessor who,
            String daily,
            String perTransfer,
            String overdraft) throws Exception {
        return mockMvc.perform(put("/api/accounts/{id}/limits", account.getId())
                .with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "dailyTransferLimit", new BigDecimal(daily),
                        "perTransferLimit", new BigDecimal(perTransfer),
                        "overdraftLimit", new BigDecimal(overdraft)))));
    }

    private void insertHeldTransfer(LedgerAccount from, LedgerAccount to) {
        jdbcTemplate.update(
                """
                INSERT INTO transfers (reference, user_id, from_account_id, to_account_id, amount, currency,
                                       status, hold_reason, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, 100.00, 'MAD', 'ON_HOLD', 'FRAUD_REVIEW', 0, ?, ?)
                """,
                UUID.randomUUID().toString(), from.getOwnerUserId(), from.getId(), to.getId(), now(), now());
    }

    /** Moves money through PostingService, the only class allowed to change a balance. */
    private void move(long debitId, long creditId, String amount) {
        postingService.post(new JournalEntryDraft(
                "TEST",
                "TEST",
                "close-test-" + UUID.randomUUID(),
                "MAD",
                null,
                List.of(
                        new PostingLine(debitId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(creditId, PostingDirection.CREDIT, new BigDecimal(amount)))));
    }

    /**
     * Flush first: PostingService changes the balance on a Hibernate entity, and Hibernate only
     * writes it at commit or before its own next query. A plain JDBC read goes around Hibernate,
     * so without the flush it would still see the old balance (only inside this one test
     * transaction; a real request commits).
     */
    private void assertBalance(String expected) {
        entityManager.flush();
        assertEquals(0, new BigDecimal(expected).compareTo(jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?", BigDecimal.class, account.getId())));
    }

    private LedgerAccount createAccount(long ownerUserId) {
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode("CURRENT").orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                Instant.now()));
    }

    private static Timestamp now() {
        return Timestamp.from(Instant.now());
    }
}

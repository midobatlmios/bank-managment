package com.bank.management.ledger.journal;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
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

/**
 * Task 1.26. A reversal is one transaction with no "rollback then save" step, so each test can
 * simply be rolled back. CURRENT product: overdraft 1,000.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ReversalTest {
    private static final long ADMIN = 1;
    private static final String REASON = "Deposit was booked on the wrong account";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PostingService postingService;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private LedgerAccount alice;
    private LedgerAccount bob;
    private long vaultId;

    @BeforeEach
    void createAccounts() {
        alice = createAccount(15);
        bob = createAccount(16);
        vaultId = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
    }

    // ---- Done when: reversing a deposit ----

    @Test
    void reversingADepositMirrorsItsPostingsAndTakesTheMoneyBack() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "1000.00");

        reverse(deposit.getId(), asAdmin(ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("REVERSAL"))
                .andExpect(jsonPath("$.source").value("REVERSAL"))
                .andExpect(jsonPath("$.sourceRef").value(deposit.getReference()))
                .andExpect(jsonPath("$.reversesEntryId").value(deposit.getId()))
                .andExpect(jsonPath("$.createdBy").value(ADMIN))
                .andExpect(jsonPath("$.description").value("Reversal: " + REASON))
                // The mirror: the vault was debited, now it is credited; Alice the other way round.
                .andExpect(jsonPath("$.postings[?(@.accountId == " + vaultId + ")].direction").value("CREDIT"))
                .andExpect(jsonPath("$.postings[?(@.accountId == " + alice.getId() + ")].direction").value("DEBIT"))
                .andExpect(jsonPath("$.postings[?(@.accountId == " + alice.getId() + ")].balanceAfter").value(0.0));

        assertBalance(alice, "0.00");
        // The original is still there, untouched, and now points to its reversal.
        mockMvc.perform(get("/api/journal-entries/{id}", deposit.getId()).with(asEmployee(7)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("DEPOSIT"))
                .andExpect(jsonPath("$.reversedByEntryId").isNumber());
        // Audited with the full reason.
        assertEquals(REASON, jdbcTemplate.queryForObject(
                """
                SELECT JSON_UNQUOTE(JSON_EXTRACT(details, '$.reason')) FROM audit_log
                WHERE action = 'JOURNAL_ENTRY_REVERSED' AND target_id = ?
                """,
                String.class,
                deposit.getId().toString()));
    }

    @Test
    void reversingATransferReversesBothSidesTogether() throws Exception {
        move("DEPOSIT", vaultId, alice.getId(), "500.00");
        JournalEntry transfer = move("TRANSFER", alice.getId(), bob.getId(), "200.00");

        reverse(transfer.getId(), asAdmin(ADMIN)).andExpect(status().isCreated());

        assertBalance(alice, "500.00");
        assertBalance(bob, "0.00");
    }

    // ---- Done when: reversing twice (409) ----

    @Test
    void reversingTheSameEntryTwiceIsRefused() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "100.00");
        reverse(deposit.getId(), asAdmin(ADMIN)).andExpect(status().isCreated());

        reverse(deposit.getId(), asAdmin(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_REVERSED"));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_entries WHERE reverses_entry_id = ?", Integer.class, deposit.getId()));
        assertBalance(alice, "0.00");
    }

    @Test
    void aReversalCannotItselfBeReversed() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "100.00");
        long reversalId = idOf(reverse(deposit.getId(), asAdmin(ADMIN)));

        reverse(reversalId, asAdmin(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
    }

    @Test
    void theSeedEntryAndInterestCannotBeReversed() throws Exception {
        long seedId = jdbcTemplate.queryForObject(
                "SELECT id FROM journal_entries WHERE source = 'SEED' AND source_ref = 'OPENING_EQUITY'", Long.class);
        reverse(seedId, asAdmin(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));

        long interestExpenseId = accountRepository.findBySystemCode("INTEREST_EXPENSE_MAD").orElseThrow().getId();
        JournalEntry interest = move("INTEREST", interestExpenseId, alice.getId(), "1.25");
        reverse(interest.getId(), asAdmin(ADMIN)).andExpect(status().isConflict());
    }

    // ---- Done when: reversal causing a NEGATIVE_BALANCE freeze ----

    @Test
    void aReversalBelowTheOverdraftStillAppliesAndAddsANegativeBalanceFreeze() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "1000.00");
        move("WITHDRAWAL", alice.getId(), vaultId, "1500.00");        // spent it: balance -500

        // Taking the 1,000 back gives -1,500, below -1,000. A normal debit would be refused;
        // a correction always applies (§8.4), then the account is frozen.
        reverse(deposit.getId(), asAdmin(ADMIN)).andExpect(status().isCreated());

        assertBalance(alice, "-1500.00");
        assertEquals(List.of("NEGATIVE_BALANCE"), activeFreezeTypes(alice));
        assertEquals(1, freezeEvents("account.frozen", alice));

        // While frozen, Alice can't send money.
        BusinessException refused = assertThrows(
                BusinessException.class,
                () -> move("WITHDRAWAL", alice.getId(), vaultId, "1.00"));
        assertEquals(ErrorCode.ACCOUNT_FROZEN, refused.getErrorCode());
    }

    @Test
    void theNegativeBalanceFreezeIsReleasedWhenTheBalanceRecovers() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "1000.00");
        move("WITHDRAWAL", alice.getId(), vaultId, "1500.00");
        reverse(deposit.getId(), asAdmin(ADMIN));                       // -1,500, frozen

        move("DEPOSIT", vaultId, alice.getId(), "400.00");              // -1,100: still below
        assertEquals(List.of("NEGATIVE_BALANCE"), activeFreezeTypes(alice));

        move("DEPOSIT", vaultId, alice.getId(), "100.00");              // -1,000: recovered
        assertEquals(List.of(), activeFreezeTypes(alice));
        assertEquals(1, freezeEvents("account.unfrozen", alice));

        // The freeze is gone and the normal rules are back: at exactly -1,000 the next debit is
        // refused for the overdraft (INSUFFICIENT_FUNDS), no longer for a freeze (ACCOUNT_FROZEN).
        BusinessException refused = assertThrows(
                BusinessException.class,
                () -> move("WITHDRAWAL", alice.getId(), vaultId, "0.01"));
        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, refused.getErrorCode());
    }

    @Test
    void aRecoveredBalanceReleasesOnlyTheNegativeBalanceFreezeNotAManualOne() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "1000.00");
        move("WITHDRAWAL", alice.getId(), vaultId, "1500.00");
        jdbcTemplate.update(
                "INSERT INTO account_freezes (account_id, type, reason, created_by, created_at) "
                        + "VALUES (?, 'MANUAL', 'Under review', 7, ?)",
                alice.getId(), Timestamp.from(Instant.now()));

        // A reversal ignores freezes too: Alice is frozen MANUAL, and it still applies.
        reverse(deposit.getId(), asAdmin(ADMIN)).andExpect(status().isCreated());
        assertEquals(List.of("MANUAL", "NEGATIVE_BALANCE"), activeFreezeTypes(alice));

        move("DEPOSIT", vaultId, alice.getId(), "2000.00");
        assertEquals(List.of("MANUAL"), activeFreezeTypes(alice));
        // Still frozen (MANUAL), so no account.unfrozen event: it would be false.
        assertEquals(0, freezeEvents("account.unfrozen", alice));
    }

    // ---- refusals and access ----

    @Test
    void aReversalTouchingAClosedAccountIsRefusedWith422() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "100.00");
        move("WITHDRAWAL", alice.getId(), vaultId, "100.00");
        jdbcTemplate.update("UPDATE ledger_accounts SET status = 'CLOSED' WHERE id = ?", alice.getId());
        entityManager.clear();

        reverse(deposit.getId(), asAdmin(ADMIN))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ACCOUNT_CLOSED"));
    }

    @Test
    void onlyAnAdminCanReverseAndOnlyStaffCanReadEntries() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "100.00");

        reverse(deposit.getId(), asEmployee(7)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/journal-entries/{id}", deposit.getId()).with(asCustomer(15)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/journal-entries/{id}", Long.MAX_VALUE).with(asAdmin(ADMIN)))
                .andExpect(status().isNotFound());
        assertBalance(alice, "100.00");
    }

    @Test
    void theReasonMustBe5To500Characters() throws Exception {
        JournalEntry deposit = move("DEPOSIT", vaultId, alice.getId(), "100.00");

        reverse(deposit.getId(), asAdmin(ADMIN), "oops")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        reverse(deposit.getId(), asAdmin(ADMIN), "x".repeat(501)).andExpect(status().isBadRequest());

        // 500 characters is fine: the entry keeps the first 255, the audit log keeps all of it.
        reverse(deposit.getId(), asAdmin(ADMIN), "x".repeat(500))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value(org.hamcrest.Matchers.hasLength(255)));
    }

    // ---- helpers ----

    private ResultActions reverse(long entryId,
            org.springframework.test.web.servlet.request.RequestPostProcessor who) throws Exception {
        return reverse(entryId, who, REASON);
    }

    private ResultActions reverse(long entryId,
            org.springframework.test.web.servlet.request.RequestPostProcessor who,
            String reason) throws Exception {
        return mockMvc.perform(post("/api/journal-entries/{id}/reverse", entryId)
                .with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"" + reason + "\"}"));
    }

    private static long idOf(ResultActions actions) throws Exception {
        return new tools.jackson.databind.ObjectMapper()
                .readTree(actions.andReturn().getResponse().getContentAsString())
                .get("id").asLong();
    }

    /** Moves money through PostingService, the only class allowed to change a balance. */
    private JournalEntry move(String type, long debitId, long creditId, String amount) {
        return postingService.post(new JournalEntryDraft(
                type,
                "TEST",
                "reversal-test-" + UUID.randomUUID(),
                "MAD",
                null,
                List.of(
                        new PostingLine(debitId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(creditId, PostingDirection.CREDIT, new BigDecimal(amount)))));
    }

    private List<String> activeFreezeTypes(LedgerAccount account) {
        entityManager.flush();
        return jdbcTemplate.queryForList(
                "SELECT type FROM account_freezes WHERE account_id = ? AND released_at IS NULL ORDER BY type",
                String.class,
                account.getId());
    }

    private int freezeEvents(String eventType, LedgerAccount account) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE event_type = ? AND JSON_EXTRACT(payload, '$.payload.accountId') = ?
                """,
                Integer.class,
                eventType,
                account.getId());
    }

    /** Flush first: Hibernate writes the new balance at commit; a plain JDBC read goes around it. */
    private void assertBalance(LedgerAccount account, String expected) {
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
}

package com.bank.management.ledger.statement;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.journal.JournalEntry;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 1.24. Statements only read, so each test is rolled back. MockMvc runs in this test's
 * thread and transaction, so it sees the postings made in {@link #createHistory()}.
 *
 * <p>Alice's history, oldest first (the first two are moved 10 days into the past):
 * deposit 1,000 → deposit 500 → transfer 200 to Bob → withdrawal 100 → fee 20. Balance 1,180.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StatementControllerTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");
    private static final long ALICE = 15;
    private static final long BOB = 16;
    private static final String FORMULA = "=HYPERLINK(\"http://evil\",\"Click\")";

    @Autowired
    private MockMvc mockMvc;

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

    private LedgerAccount alice;
    private LedgerAccount bob;
    private long vaultId;
    private String deposit1Ref;
    private String transferRef;
    private String feeEntryRef;
    private LocalDate today;
    private LocalDate tenDaysAgo;

    @BeforeEach
    void createHistory() {
        alice = createAccount(ALICE);
        bob = createAccount(BOB);
        vaultId = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
        long feeIncomeId = accountRepository.findBySystemCode("FEE_INCOME_MAD").orElseThrow().getId();

        deposit1Ref = UUID.randomUUID().toString();
        JournalEntry deposit1 = post("DEPOSIT", "CASH_DESK", deposit1Ref, null, vaultId, alice.getId(), "1000.00");
        JournalEntry deposit2 = post("DEPOSIT", "CASH_DESK", UUID.randomUUID().toString(), null,
                vaultId, alice.getId(), "500.00");
        transferRef = UUID.randomUUID().toString();
        post("TRANSFER", "TRANSFER", transferRef, FORMULA, alice.getId(), bob.getId(), "200.00");
        post("WITHDRAWAL", "CASH_DESK", UUID.randomUUID().toString(), null, alice.getId(), vaultId, "100.00");
        JournalEntry fee = post("FEE", "MONTHLY_FEE", alice.getId() + ":2026-11", "Monthly fee",
                alice.getId(), feeIncomeId, "20.00");
        feeEntryRef = fee.getReference();

        // Move both deposits 10 days back, so the date filter has something to split.
        Instant past = Instant.now().minus(10, ChronoUnit.DAYS);
        jdbcTemplate.update(
                "UPDATE postings SET created_at = ? WHERE entry_id IN (?, ?)",
                Timestamp.from(past), deposit1.getId(), deposit2.getId());
        entityManager.clear();

        today = LocalDate.now(CASABLANCA);
        tenDaysAgo = past.atZone(CASABLANCA).toLocalDate();
    }

    // ---- JSON statement ----

    @Test
    void statementIsPagedNewestFirstWithBalanceAfterTypeAndReference() throws Exception {
        statement(ALICE, "size", "2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.content.length()").value(2))
                // Newest first: the fee, then the withdrawal.
                .andExpect(jsonPath("$.content[0].entryType").value("FEE"))
                .andExpect(jsonPath("$.content[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.content[0].amount").value(20.00))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(1180.00))
                .andExpect(jsonPath("$.content[0].description").value("Monthly fee"))
                // A bank-made entry shows the journal entry's own reference.
                .andExpect(jsonPath("$.content[0].reference").value(feeEntryRef))
                .andExpect(jsonPath("$.content[1].entryType").value("WITHDRAWAL"))
                .andExpect(jsonPath("$.content[1].balanceAfter").value(1200.00));

        statement(ALICE, "size", "2", "page", "2")
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(1000.00))
                // A cash operation shows its own reference, the one the cashier got back.
                .andExpect(jsonPath("$.content[0].reference").value(deposit1Ref));
    }

    @Test
    void aTransferLineShowsTheTransferReferenceAndEachSideSeesOnlyItsOwnPosting() throws Exception {
        statement(BOB)
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].entryType").value("TRANSFER"))
                .andExpect(jsonPath("$.content[0].direction").value("CREDIT"))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(200.00))
                .andExpect(jsonPath("$.content[0].reference").value(transferRef));
    }

    @Test
    void dateFilterUsesWholeBankDaysWithToIncluded() throws Exception {
        statement(ALICE, "from", today.toString())
                .andExpect(jsonPath("$.totalElements").value(3));
        statement(ALICE, "to", today.minusDays(1).toString())
                .andExpect(jsonPath("$.totalElements").value(2));
        statement(ALICE, "from", tenDaysAgo.toString(), "to", tenDaysAgo.toString())
                .andExpect(jsonPath("$.totalElements").value(2));
        statement(ALICE, "from", today.plusDays(1).toString())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void fromAfterToIsRejected() throws Exception {
        statement(ALICE, "from", today.toString(), "to", today.minusDays(1).toString())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void ownerAndStaffCanReadAStatementButNobodyElse() throws Exception {
        mockMvc.perform(get("/api/accounts/{id}/statement", alice.getId()).with(asEmployee(7)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(5));
        // Bob received money from Alice, but her statement is still not his: 404.
        mockMvc.perform(get("/api/accounts/{id}/statement", alice.getId()).with(asCustomer(BOB)))
                .andExpect(status().isNotFound());
        // System accounts have no statement (no balance_after); staff get 404 like a missing account.
        mockMvc.perform(get("/api/accounts/{id}/statement", vaultId).with(asEmployee(7)))
                .andExpect(status().isNotFound());
    }

    // ---- CSV export ----

    @Test
    void csvHasAHeaderAndOneLinePerPostingOldestFirst() throws Exception {
        String csv = export(ALICE, alice, tenDaysAgo, today)
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"statement-" + tenDaysAgo + "-to-" + today + ".csv\""))
                .andReturn().getResponse().getContentAsString();

        List<String> lines = csv.lines().toList();
        assertEquals(1 + 5, lines.size(), csv);
        assertEquals(StatementCsv.HEADER, lines.get(0));
        // Oldest first, so balance_after grows/shrinks top to bottom like a paper statement.
        assertTrue(lines.get(1).contains(",DEPOSIT,CREDIT,1000.00,1000.00,MAD,," + deposit1Ref), lines.get(1));
        assertTrue(lines.get(5).contains(",FEE,DEBIT,20.00,1180.00,MAD,Monthly fee," + feeEntryRef), lines.get(5));
        assertTrue(csv.endsWith("\r\n"));
    }

    @Test
    void aFormulaTypedBySomeoneElseIsHarmlessInMyCsv() throws Exception {
        // Alice wrote the description; it lands in Bob's file.
        String csv = export(BOB, bob, today, today).andReturn().getResponse().getContentAsString();

        assertTrue(csv.contains(",\"'=HYPERLINK(\"\"http://evil\"\",\"\"Click\"\")\"," + transferRef), csv);
    }

    @Test
    void exportNeedsBothDatesAndAtMostAYear() throws Exception {
        mockMvc.perform(get("/api/accounts/{id}/statement/export", alice.getId())
                        .param("from", today.toString())
                        .with(asCustomer(ALICE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        export(ALICE, alice, today.minusDays(366), today)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        export(ALICE, alice, today.minusDays(365), today)
                .andExpect(status().isOk());
    }

    @Test
    void someoneElsesExportIsNotFound() throws Exception {
        export(BOB, alice, today, today).andExpect(status().isNotFound());
    }

    // ---- helpers ----

    private ResultActions statement(long userId, String... params) throws Exception {
        LedgerAccount account = userId == ALICE ? alice : bob;
        var request = get("/api/accounts/{id}/statement", account.getId()).with(asCustomer(userId));
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mockMvc.perform(request);
    }

    private ResultActions export(long userId, LedgerAccount account, LocalDate from, LocalDate to)
            throws Exception {
        return mockMvc.perform(get("/api/accounts/{id}/statement/export", account.getId())
                .param("from", from.toString())
                .param("to", to.toString())
                .with(asCustomer(userId)));
    }

    private LedgerAccount createAccount(long ownerUserId) {
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode("CURRENT").orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                Instant.now()));
    }

    /** Moves {@code amount} from {@code debitId} to {@code creditId} through PostingService. */
    private JournalEntry post(
            String type,
            String source,
            String sourceRef,
            String description,
            long debitId,
            long creditId,
            String amount) {
        return postingService.post(new JournalEntryDraft(
                type,
                source,
                sourceRef,
                "MAD",
                description,
                List.of(
                        new PostingLine(debitId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(creditId, PostingDirection.CREDIT, new BigDecimal(amount)))));
    }
}

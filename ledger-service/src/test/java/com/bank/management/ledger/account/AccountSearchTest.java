package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 1.27: one test per filter, plus paging, sorting and roles. Read-only, so rolled back.
 *
 * <pre>
 *   owner X:  a1 CURRENT  ACTIVE   balance  500
 *             a2 SAVINGS  ACTIVE   balance    0  frozen
 *   owner Y:  a3 CURRENT  CLOSED   balance    0
 *             a4 CURRENT  ACTIVE   balance -200
 * </pre>
 * Filters that don't name an owner may also match other accounts in ledger_test, so those
 * tests check "contains these, not those" instead of an exact list.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AccountSearchTest {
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

    private long ownerX;
    private long ownerY;
    private LedgerAccount a1;
    private LedgerAccount a2;
    private LedgerAccount a3;
    private LedgerAccount a4;

    @BeforeEach
    void createAccounts() {
        ownerX = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        ownerY = ownerX + 1;
        a1 = createAccount(ownerX, "CURRENT");
        a2 = createAccount(ownerX, "SAVINGS");
        a3 = createAccount(ownerY, "CURRENT");
        a4 = createAccount(ownerY, "CURRENT");
        long vaultId = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
        move(vaultId, a1.getId(), "500.00");
        move(a4.getId(), vaultId, "200.00");

        // Write the balances first, then change rows with SQL, then forget Hibernate's copies.
        // In the other order, a later flush would write the stale ACTIVE status back over CLOSED.
        entityManager.flush();
        jdbcTemplate.update(
                "INSERT INTO account_freezes (account_id, type, reason, created_by, created_at) "
                        + "VALUES (?, 'MANUAL', 'Search test', 7, ?)",
                a2.getId(), Timestamp.from(Instant.now()));
        jdbcTemplate.update("UPDATE ledger_accounts SET status = 'CLOSED' WHERE id = ?", a3.getId());
        entityManager.clear();
    }

    // ---- each filter ----

    @Test
    void noFiltersListsCustomerAccountsButNeverSystemAccounts() throws Exception {
        List<Long> ids = ids(Map.of());
        assertTrue(ids.containsAll(List.of(a1.getId(), a2.getId(), a3.getId(), a4.getId())));
        long vaultId = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
        assertFalse(ids.contains(vaultId));
    }

    @Test
    void byAccountNumber() throws Exception {
        assertEquals(List.of(a1.getId()), ids(Map.of("accountNumber", a1.getAccountNumber())));
    }

    @Test
    void byOwner() throws Exception {
        assertEquals(Set.of(a1.getId(), a2.getId()), Set.copyOf(ids(Map.of("ownerUserId", ownerX))));
    }

    @Test
    void byStatus() throws Exception {
        List<Long> closed = ids(Map.of("status", "CLOSED"));
        assertTrue(closed.contains(a3.getId()));
        assertFalse(closed.contains(a1.getId()) || closed.contains(a2.getId()) || closed.contains(a4.getId()));
    }

    @Test
    void byProduct() throws Exception {
        List<Long> savings = ids(Map.of("productCode", "SAVINGS"));
        assertTrue(savings.contains(a2.getId()));
        assertFalse(savings.contains(a1.getId()));
    }

    @Test
    void byFrozenYesAndNo() throws Exception {
        List<Long> frozen = ids(Map.of("frozen", true));
        assertTrue(frozen.contains(a2.getId()));
        assertFalse(frozen.contains(a1.getId()) || frozen.contains(a3.getId()) || frozen.contains(a4.getId()));

        List<Long> notFrozen = ids(Map.of("frozen", false));
        assertTrue(notFrozen.containsAll(List.of(a1.getId(), a3.getId(), a4.getId())));
        assertFalse(notFrozen.contains(a2.getId()));

        // The row itself says so too.
        search(asEmployee(7), Map.of("accountNumber", a2.getAccountNumber()))
                .andExpect(jsonPath("$.content[0].frozen").value(true))
                .andExpect(jsonPath("$.content[0].productCode").value("SAVINGS"));
    }

    @Test
    void byBalanceRangeWithBothEndsIncluded() throws Exception {
        List<Long> zeroToHundred = ids(Map.of("minBalance", 0, "maxBalance", 100));
        assertTrue(zeroToHundred.containsAll(List.of(a2.getId(), a3.getId())));
        assertFalse(zeroToHundred.contains(a1.getId()) || zeroToHundred.contains(a4.getId()));

        assertTrue(ids(Map.of("minBalance", -200, "maxBalance", -200)).contains(a4.getId()));
        assertTrue(ids(Map.of("minBalance", 500)).contains(a1.getId()));
        assertFalse(ids(Map.of("maxBalance", 499.99)).contains(a1.getId()));
    }

    @Test
    void filtersCombineWithAnd() throws Exception {
        assertEquals(List.of(a1.getId()), ids(Map.of("ownerUserId", ownerX, "frozen", false)));
        assertEquals(List.of(), ids(Map.of("ownerUserId", ownerX, "status", "CLOSED")));
    }

    // ---- paging and sorting ----

    @Test
    void sortsByBalanceBothWaysAndPages() throws Exception {
        assertEquals(List.of(a4.getId(), a3.getId()),
                ids(Map.of("ownerUserId", ownerY, "sortBy", "balance", "direction", "ASC")));
        assertEquals(List.of(a3.getId(), a4.getId()),
                ids(Map.of("ownerUserId", ownerY, "sortBy", "balance", "direction", "DESC")));

        search(asEmployee(7), Map.of("ownerUserId", ownerY, "sortBy", "balance", "page", 1, "size", 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(a3.getId()));
    }

    @Test
    void badSearchesAreRejectedWith400() throws Exception {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(
                Map.of("sortBy", "ownerDisplayName"),          // not an allowed sort field
                Map.of("minBalance", 100, "maxBalance", 10),    // empty range
                Map.of("accountNumber", "123"),                 // not 24 digits
                Map.of("size", 101))) {
            search(asEmployee(7), bad)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    // ---- roles ----

    @Test
    void employeesAndAdminsCanSearchCustomersCannot() throws Exception {
        search(asEmployee(7), Map.of("ownerUserId", ownerX)).andExpect(status().isOk());
        search(asAdmin(1), Map.of("ownerUserId", ownerX)).andExpect(status().isOk());
        search(asCustomer(ownerX), Map.of("ownerUserId", ownerX)).andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private List<Long> ids(Map<String, Object> filters) throws Exception {
        Map<String, Object> request = new HashMap<>(filters);
        request.putIfAbsent("size", 100);
        JsonNode body = objectMapper.readTree(search(asEmployee(7), request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        List<Long> ids = new ArrayList<>();
        body.get("content").forEach(row -> ids.add(row.get("id").asLong()));
        return ids;
    }

    private ResultActions search(RequestPostProcessor who, Map<String, Object> filters) throws Exception {
        return mockMvc.perform(post("/api/accounts/search")
                .with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(filters)));
    }

    private LedgerAccount createAccount(long ownerUserId, String productCode) {
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode(productCode).orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                Instant.now()));
    }

    private void move(long debitId, long creditId, String amount) {
        postingService.post(new JournalEntryDraft(
                "TEST", "TEST", "search-test-" + UUID.randomUUID(), "MAD", null,
                List.of(
                        new PostingLine(debitId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(creditId, PostingDirection.CREDIT, new BigDecimal(amount)))));
    }
}

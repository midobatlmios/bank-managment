package com.bank.management.ledger.admin;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 1.27, admin stats. ledger_test may already hold other rows, so each test reads the
 * stats before and after adding its own rows and checks the <em>difference</em>.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdminStatsTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");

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
    private JdbcTemplate jdbcTemplate;

    private LedgerAccount from;
    private LedgerAccount to;
    private LocalDate today;
    private Instant startOfToday;

    @BeforeEach
    void setUp() {
        from = createAccount(15, "CURRENT");
        to = createAccount(16, "CURRENT");
        today = LocalDate.now(CASABLANCA);
        startOfToday = today.atStartOfDay(CASABLANCA).toInstant();
    }

    @Test
    void volumeCountsCompletedTransfersByTheBankDayTheyCompleted() throws Exception {
        JsonNode before = stats(7);

        insertTransfer("COMPLETED", "100.00", Instant.now());
        // 10 minutes after local midnight: still "yesterday" in UTC, but today for the bank.
        insertTransfer("COMPLETED", "50.00", startOfToday.plus(10, ChronoUnit.MINUTES));
        // 10 minutes before local midnight: yesterday.
        insertTransfer("COMPLETED", "30.00", startOfToday.minus(10, ChronoUnit.MINUTES));
        // Not completed: no volume.
        insertTransfer("ON_HOLD", "70.00", null);

        JsonNode after = stats(7);
        assertEquals(2, dayCount(after, today) - dayCount(before, today));
        assertEquals(0, new BigDecimal("150.00").compareTo(dayAmount(after, today).subtract(dayAmount(before, today))));
        LocalDate yesterday = today.minusDays(1);
        assertEquals(1, dayCount(after, yesterday) - dayCount(before, yesterday));
        assertEquals(0, new BigDecimal("30.00").compareTo(
                dayAmount(after, yesterday).subtract(dayAmount(before, yesterday))));
    }

    @Test
    void transfersByStatusCountsAndTotalsEveryStatus() throws Exception {
        JsonNode before = stats(1);

        insertTransfer("COMPLETED", "100.00", Instant.now());
        insertTransfer("ON_HOLD", "70.00", null);
        insertTransfer("FAILED", "20.00", null);
        insertTransfer("FAILED", "5.00", null);

        JsonNode after = stats(1);
        assertEquals(1, statusCount(after, "COMPLETED") - statusCount(before, "COMPLETED"));
        assertEquals(1, statusCount(after, "ON_HOLD") - statusCount(before, "ON_HOLD"));
        assertEquals(2, statusCount(after, "FAILED") - statusCount(before, "FAILED"));
        assertEquals(0, new BigDecimal("25.00").compareTo(
                statusAmount(after, "FAILED").subtract(statusAmount(before, "FAILED"))));
    }

    @Test
    void accountsAreCountedByProductAndStatus() throws Exception {
        JsonNode before = stats(1);

        createAccount(17, "SAVINGS");
        LedgerAccount closed = createAccount(18, "CURRENT");
        jdbcTemplate.update("UPDATE ledger_accounts SET status = 'CLOSED' WHERE id = ?", closed.getId());

        JsonNode after = stats(1);
        assertEquals(1, accountCount(after, "SAVINGS", "ACTIVE") - accountCount(before, "SAVINGS", "ACTIVE"));
        assertEquals(1, accountCount(after, "CURRENT", "CLOSED") - accountCount(before, "CURRENT", "CLOSED"));
        assertEquals(0, accountCount(after, "CURRENT", "ACTIVE") - accountCount(before, "CURRENT", "ACTIVE"));
    }

    @Test
    void everyDayInTheRangeIsListedOldestFirstEvenWithoutTransfers() throws Exception {
        mockMvc.perform(get("/api/admin/stats").param("days", "7").with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value(today.minusDays(6).toString()))
                .andExpect(jsonPath("$.to").value(today.toString()))
                .andExpect(jsonPath("$.volumePerDay.length()").value(7))
                .andExpect(jsonPath("$.volumePerDay[0].date").value(today.minusDays(6).toString()))
                .andExpect(jsonPath("$.volumePerDay[6].date").value(today.toString()));

        mockMvc.perform(get("/api/admin/stats").with(asAdmin(1)))
                .andExpect(jsonPath("$.volumePerDay.length()").value(30));
    }

    @Test
    void daysMustBeBetween1And366() throws Exception {
        mockMvc.perform(get("/api/admin/stats").param("days", "0").with(asAdmin(1)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/admin/stats").param("days", "367").with(asAdmin(1)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminsSeeStats() throws Exception {
        mockMvc.perform(get("/api/admin/stats").with(asEmployee(7))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/stats").with(asCustomer(15))).andExpect(status().isForbidden());
    }

    // ---- helpers ----

    private JsonNode stats(int days) throws Exception {
        return objectMapper.readTree(mockMvc.perform(get("/api/admin/stats")
                        .param("days", Integer.toString(days))
                        .with(asAdmin(1)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private void insertTransfer(String status, String amount, Instant completedAt) {
        Timestamp created = Timestamp.from(completedAt == null ? Instant.now() : completedAt);
        jdbcTemplate.update(
                """
                INSERT INTO transfers (reference, user_id, from_account_id, to_account_id, amount, currency,
                                       status, completed_at, version, created_at, updated_at)
                VALUES (?, 15, ?, ?, ?, 'MAD', ?, ?, 0, ?, ?)
                """,
                UUID.randomUUID().toString(), from.getId(), to.getId(), new BigDecimal(amount), status,
                completedAt == null ? null : Timestamp.from(completedAt), created, created);
    }

    private static long dayCount(JsonNode stats, LocalDate day) {
        return dayRow(stats, day).get("transfers").asLong();
    }

    private static BigDecimal dayAmount(JsonNode stats, LocalDate day) {
        return dayRow(stats, day).get("amount").decimalValue();
    }

    private static JsonNode dayRow(JsonNode stats, LocalDate day) {
        for (JsonNode row : stats.get("volumePerDay")) {
            if (row.get("date").asText().equals(day.toString())) {
                return row;
            }
        }
        throw new AssertionError("no volume row for " + day);
    }

    private static long statusCount(JsonNode stats, String status) {
        for (JsonNode row : stats.get("transfersByStatus")) {
            if (row.get("status").asText().equals(status)) {
                return row.get("count").asLong();
            }
        }
        return 0;
    }

    private static BigDecimal statusAmount(JsonNode stats, String status) {
        for (JsonNode row : stats.get("transfersByStatus")) {
            if (row.get("status").asText().equals(status)) {
                return row.get("amount").decimalValue();
            }
        }
        return BigDecimal.ZERO;
    }

    private static long accountCount(JsonNode stats, String product, String status) {
        for (JsonNode row : stats.get("accountsByProductAndStatus")) {
            if (row.get("productCode").asText().equals(product) && row.get("status").asText().equals(status)) {
                return row.get("count").asLong();
            }
        }
        return 0;
    }

    private LedgerAccount createAccount(long ownerUserId, String productCode) {
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode(productCode).orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                Instant.now()));
    }
}

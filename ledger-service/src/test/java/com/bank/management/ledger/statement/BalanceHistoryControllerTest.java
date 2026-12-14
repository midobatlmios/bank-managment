package com.bank.management.ledger.statement;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 7B.6. Reads only, so each test is rolled back (MockMvc runs in this test's transaction).
 *
 * <p>Alice's account was opened 20 days ago. Her postings, in Casablanca time (day 0 = today):
 * <pre>
 * day -5 09:00  deposit 1,000          → 1,000
 * day -5 15:00  withdrawal 100         →   900
 * day -3 10:00  deposit 500            → 1,400
 * day -3 10:00  deposit 50 (same time) → 1,450   the higher id is the later one, as on the statement
 * day -2 23:30  transfer 200 to Bob    → 1,250
 * day -1 00:30  deposit 10             → 1,260   23:30 UTC on day -2: the bank day is day -1
 * </pre>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class BalanceHistoryControllerTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");
    private static final long ALICE = 25;
    private static final long BOB = 26;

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

    // Money read as BigDecimal, never through a double.
    private final JsonMapper json = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private LedgerAccount alice;
    private LocalDate today;

    @BeforeEach
    void createHistory() {
        today = LocalDate.now(CASABLANCA);
        alice = createAccount(ALICE, today.minusDays(20));
        LedgerAccount bob = createAccount(BOB, today.minusDays(20));
        long vault = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();

        // Posted in this order (so balance_after runs 1,000 → 1,260), then each moved to its time.
        postAt(-5, "09:00", vault, alice.getId(), "1000.00");
        postAt(-5, "15:00", alice.getId(), vault, "100.00");
        postAt(-3, "10:00", vault, alice.getId(), "500.00");
        postAt(-3, "10:00", vault, alice.getId(), "50.00");
        postAt(-2, "23:30", alice.getId(), bob.getId(), "200.00");
        postAt(-1, "00:30", vault, alice.getId(), "10.00");
        entityManager.clear();
    }

    @Test
    void eachDayIsTheBalanceAfterItsLastPostingAndEmptyDaysRepeatTheDayBefore() throws Exception {
        Map<LocalDate, BigDecimal> history = history(ALICE, 7);

        assertEquals(
                Map.of(
                        today.minusDays(6), new BigDecimal("0.00"), // opened, nothing yet
                        today.minusDays(5), new BigDecimal("900.00"),
                        today.minusDays(4), new BigDecimal("900.00"), // empty: the day before
                        today.minusDays(3), new BigDecimal("1450.00"), // same time: higher id last
                        today.minusDays(2), new BigDecimal("1250.00"),
                        today.minusDays(1), new BigDecimal("1260.00"), // 00:30 is this bank day
                        today, new BigDecimal("1260.00")),
                history);
        // Oldest first, ending today.
        assertEquals(today.minusDays(6), history.keySet().iterator().next());
    }

    @Test
    void eachDayEqualsTheStatementsLastBalanceAfterOfThatDay() throws Exception {
        // The statement, newest first: the first line met for a day is that day's last one.
        JsonNode lines = read(mockMvc.perform(get("/api/accounts/{id}/statement", alice.getId())
                        .param("size", "100")
                        .with(asCustomer(ALICE))))
                .get("content");
        Map<LocalDate, BigDecimal> lastOfDay = new LinkedHashMap<>();
        for (JsonNode line : lines) {
            LocalDate day = ZonedDateTime.parse(line.get("createdAt").asString())
                    .withZoneSameInstant(CASABLANCA)
                    .toLocalDate();
            lastOfDay.putIfAbsent(day, line.get("balanceAfter").decimalValue());
        }
        assertFalse(lastOfDay.isEmpty());

        Map<LocalDate, BigDecimal> history = history(ALICE, 30);
        lastOfDay.forEach((day, balance) ->
                assertEquals(0, balance.compareTo(history.get(day)), "day " + day));
    }

    @Test
    void aWindowStartingOnAnEmptyDayCarriesTheEarlierBalance() throws Exception {
        // Starts on day -4, which has no posting: its value comes from day -5's last posting.
        Map<LocalDate, BigDecimal> history = history(ALICE, 5);
        assertEquals(5, history.size());
        assertEquals(new BigDecimal("900.00"), history.get(today.minusDays(4)));
    }

    @Test
    void theListStartsOnTheDayTheAccountWasOpened() throws Exception {
        Map<LocalDate, BigDecimal> history = history(ALICE, 366);
        assertEquals(21, history.size()); // opened 20 days ago, plus today
        assertEquals(today.minusDays(20), history.keySet().iterator().next());
    }

    @Test
    void anotherCustomerGetsA404AndStaffMayRead() throws Exception {
        mockMvc.perform(get("/api/accounts/{id}/balance-history", alice.getId()).with(asCustomer(BOB)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/accounts/{id}/balance-history", alice.getId()).with(asEmployee(3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.days.length()").value(21)); // 90 days asked, opened 20 days ago
    }

    @Test
    void daysMustBeBetween1And366() throws Exception {
        for (String days : List.of("0", "367")) {
            mockMvc.perform(get("/api/accounts/{id}/balance-history", alice.getId())
                            .param("days", days)
                            .with(asCustomer(ALICE)))
                    .andExpect(status().isBadRequest());
        }
    }

    // ---- helpers ----

    private Map<LocalDate, BigDecimal> history(long userId, int days) throws Exception {
        JsonNode body = read(mockMvc.perform(get("/api/accounts/{id}/balance-history", alice.getId())
                .param("days", String.valueOf(days))
                .with(asCustomer(userId))));
        Map<LocalDate, BigDecimal> result = new LinkedHashMap<>();
        for (JsonNode day : body.get("days")) {
            result.put(LocalDate.parse(day.get("date").asString()), day.get("balance").decimalValue().setScale(2));
        }
        return result;
    }

    private JsonNode read(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return json.readTree(actions.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private LedgerAccount createAccount(long ownerUserId, LocalDate openedOn) {
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode("CURRENT").orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                openedOn.atTime(8, 0).atZone(CASABLANCA).toInstant()));
    }

    /** Moves money through PostingService, then puts its postings at that Casablanca time. */
    private void postAt(int dayOffset, String localTime, long debitId, long creditId, String amount) {
        JournalEntry entry = postingService.post(new JournalEntryDraft(
                "DEPOSIT",
                "CASH_DESK",
                UUID.randomUUID().toString(),
                "MAD",
                null,
                List.of(
                        new PostingLine(debitId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(creditId, PostingDirection.CREDIT, new BigDecimal(amount)))));
        ZonedDateTime when = today.plusDays(dayOffset).atTime(LocalTime.parse(localTime)).atZone(CASABLANCA);
        jdbcTemplate.update(
                "UPDATE postings SET created_at = ? WHERE entry_id = ?",
                Timestamp.from(when.toInstant()), entry.getId());
    }
}

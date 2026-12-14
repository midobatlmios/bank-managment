package com.bank.management.ledger.statement;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import java.time.LocalTime;
import java.time.YearMonth;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Task 7B.7. Reads only, so each test is rolled back (MockMvc runs in this test's transaction).
 *
 * <p>Alice's account was opened three months ago (month -3). Her postings, Casablanca time:
 * <pre>
 * month -3                nothing                       → 0 in, 0 out
 * month -2 day 10 12:00   deposit 1,000                 in
 * month -2 day 20 12:00   withdrawal 300                out
 * month -1 day 1  00:30   deposit 40                    in   (23:30 UTC the day before: still month -1)
 * month -1 last day 23:30 transfer 25 to Bob            out
 * this month (now)        deposit 200, then reversed    in 200, out 200 (the reversal is a debit)
 * </pre>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MonthlySummaryControllerTest {
    private static final ZoneId CASABLANCA = ZoneId.of("Africa/Casablanca");
    private static final long ALICE = 35;
    private static final long BOB = 36;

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
    private YearMonth thisMonth;

    @BeforeEach
    void createHistory() throws Exception {
        thisMonth = YearMonth.now(CASABLANCA);
        YearMonth opened = thisMonth.minusMonths(3);
        alice = createAccount(ALICE, opened);
        LedgerAccount bob = createAccount(BOB, opened);
        long vault = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();

        moveTo(postEntry("DEPOSIT", vault, alice.getId(), "1000.00"), at(-2, 10, "12:00"));
        moveTo(postEntry("WITHDRAWAL", alice.getId(), vault, "300.00"), at(-2, 20, "12:00"));
        moveTo(postEntry("DEPOSIT", vault, alice.getId(), "40.00"), at(-1, 1, "00:30"));
        moveTo(postEntry("TRANSFER", alice.getId(), bob.getId(), "25.00"),
                at(-1, thisMonth.minusMonths(1).lengthOfMonth(), "23:30"));
        JournalEntry recent = postEntry("DEPOSIT", vault, alice.getId(), "200.00");
        entityManager.flush();
        entityManager.clear();

        // A reversal, made the real way: an admin through the API.
        mockMvc.perform(post("/api/journal-entries/{id}/reverse", recent.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Booked on the wrong account\"}")
                        .with(asAdmin(1)))
                .andExpect(status().isCreated()); // a new journal entry
    }

    @Test
    void eachMonthHoldsItsCreditsDebitsAndPostingsAndEmptyMonthsAreZero() throws Exception {
        assertEquals(
                Map.of(
                        thisMonth.minusMonths(3), List.of(money("0.00"), money("0.00"), 0L),
                        thisMonth.minusMonths(2), List.of(money("1000.00"), money("300.00"), 2L),
                        thisMonth.minusMonths(1), List.of(money("40.00"), money("25.00"), 2L),
                        thisMonth, List.of(money("200.00"), money("200.00"), 2L)),
                summary(ALICE, 4));
    }

    @Test
    void theTotalsEqualTheSumsOfTheStatementForEachMonth() throws Exception {
        Map<YearMonth, List<Object>> fromStatement = new LinkedHashMap<>();
        JsonNode lines = read(mockMvc.perform(get("/api/accounts/{id}/statement", alice.getId())
                        .param("size", "100")
                        .with(asCustomer(ALICE))))
                .get("content");
        for (JsonNode line : lines) {
            YearMonth month = YearMonth.from(
                    ZonedDateTime.parse(line.get("createdAt").asString()).withZoneSameInstant(CASABLANCA));
            BigDecimal amount = line.get("amount").decimalValue();
            boolean credit = "CREDIT".equals(line.get("direction").asString());
            List<Object> sums = fromStatement.computeIfAbsent(
                    month, m -> new java.util.ArrayList<>(List.of(money("0.00"), money("0.00"), 0L)));
            sums.set(credit ? 0 : 1, ((BigDecimal) sums.get(credit ? 0 : 1)).add(amount).setScale(2));
            sums.set(2, (Long) sums.get(2) + 1);
        }
        assertEquals(6, lines.size()); // her 5 postings plus the reversal

        Map<YearMonth, List<Object>> summary = summary(ALICE, 4);
        fromStatement.forEach((month, sums) -> assertEquals(sums, summary.get(month), "month " + month));
    }

    @Test
    void theListEndsWithThisMonthOldestFirst() throws Exception {
        Map<YearMonth, List<Object>> summary = summary(ALICE, 12);
        assertEquals(12, summary.size()); // zero-filled, also before the account was opened
        assertEquals(thisMonth.minusMonths(11), summary.keySet().iterator().next());
        assertEquals(List.of(money("200.00"), money("200.00"), 2L), summary.get(thisMonth));
    }

    @Test
    void oneMonthIsThisMonth() throws Exception {
        assertEquals(Map.of(thisMonth, List.of(money("200.00"), money("200.00"), 2L)), summary(ALICE, 1));
    }

    @Test
    void anotherCustomerGetsA404AndStaffMayRead() throws Exception {
        mockMvc.perform(get("/api/accounts/{id}/monthly-summary", alice.getId()).with(asCustomer(BOB)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/accounts/{id}/monthly-summary", alice.getId()).with(asEmployee(3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.months.length()").value(MonthlySummaryService.DEFAULT_MONTHS))
                .andExpect(jsonPath("$.months[11].month").value(thisMonth.toString()));
    }

    @Test
    void zeroOr25MonthsIsA400() throws Exception {
        for (String months : List.of("0", "25")) {
            mockMvc.perform(get("/api/accounts/{id}/monthly-summary", alice.getId())
                            .param("months", months)
                            .with(asCustomer(ALICE)))
                    .andExpect(status().isBadRequest());
        }
    }

    // ---- helpers ----

    /** month → [money in, money out, postings] */
    private Map<YearMonth, List<Object>> summary(long userId, int months) throws Exception {
        JsonNode body = read(mockMvc.perform(get("/api/accounts/{id}/monthly-summary", alice.getId())
                .param("months", String.valueOf(months))
                .with(asCustomer(userId))));
        Map<YearMonth, List<Object>> result = new LinkedHashMap<>();
        for (JsonNode month : body.get("months")) {
            result.put(YearMonth.parse(month.get("month").asString()), List.of(
                    month.get("moneyIn").decimalValue().setScale(2),
                    month.get("moneyOut").decimalValue().setScale(2),
                    month.get("postings").asLong()));
        }
        return result;
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return json.readTree(actions.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private ZonedDateTime at(int monthOffset, int day, String localTime) {
        return thisMonth.plusMonths(monthOffset).atDay(day).atTime(LocalTime.parse(localTime)).atZone(CASABLANCA);
    }

    private LedgerAccount createAccount(long ownerUserId, YearMonth openedIn) {
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode("CURRENT").orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                openedIn.atDay(1).atTime(8, 0).atZone(CASABLANCA).toInstant()));
    }

    /** Moves money through PostingService. */
    private JournalEntry postEntry(String type, long debitId, long creditId, String amount) {
        return postingService.post(new JournalEntryDraft(
                type,
                "TRANSFER".equals(type) ? "TRANSFER" : "CASH_DESK",
                UUID.randomUUID().toString(),
                "MAD",
                null,
                List.of(
                        new PostingLine(debitId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(creditId, PostingDirection.CREDIT, new BigDecimal(amount)))));
    }

    /** Puts an entry's postings at that Casablanca time. */
    private void moveTo(JournalEntry entry, ZonedDateTime when) {
        jdbcTemplate.update(
                "UPDATE postings SET created_at = ? WHERE entry_id = ?",
                Timestamp.from(when.toInstant()), entry.getId());
    }
}

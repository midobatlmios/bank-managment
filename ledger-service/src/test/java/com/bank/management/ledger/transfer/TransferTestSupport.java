package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.fraud.TestFraudClient;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Shared setup for the transfer tests: two fresh accounts (Alice and Bob), helpers, and cleanup.
 *
 * <p>Not @Transactional on purpose: a failed transfer rolls back one transaction and saves
 * FAILED in a new one (§8.5 step 7). Inside a test-wide transaction both would be the same
 * transaction and the test would prove nothing. So the tests really commit, and
 * {@link #cleanUp()} deletes what they made.
 *
 * <p>Seeded CURRENT product: overdraft 1,000, per-transfer 2,000, daily 5,000.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
abstract class TransferTestSupport {
    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected TestFraudClient fraudClient;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private PostingService postingService;

    private final List<Long> accountIds = new ArrayList<>();
    protected long aliceId;
    protected long bobId;
    protected LedgerAccount alice;
    protected LedgerAccount bob;

    @BeforeEach
    void createAccounts() {
        // Random user ids: idempotency scopes ("transfer:{userId}") never clash between runs.
        aliceId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        bobId = aliceId + 1;
        alice = createAccount(aliceId);
        bob = createAccount(bobId);
    }

    @AfterEach
    void cleanUp() {
        // The fraud stub is one shared bean: put it back to ALLOW for the next test.
        fraudClient.reset();
        for (Long accountId : accountIds) {
            List<Long> entryIds = jdbcTemplate.queryForList(
                    "SELECT DISTINCT entry_id FROM postings WHERE account_id = ?", Long.class, accountId);
            jdbcTemplate.update(
                    """
                    DELETE FROM outbox_events WHERE aggregate_type = 'transfer' AND aggregate_id IN (
                        SELECT CAST(id AS CHAR) FROM transfers WHERE from_account_id = ? OR to_account_id = ?)
                    """,
                    accountId, accountId);
            jdbcTemplate.update(
                    "DELETE FROM transfers WHERE from_account_id = ? OR to_account_id = ?", accountId, accountId);
            for (Long entryId : entryIds) {
                jdbcTemplate.update("DELETE FROM postings WHERE entry_id = ?", entryId);
                jdbcTemplate.update("DELETE FROM journal_entries WHERE id = ?", entryId);
            }
            jdbcTemplate.update("DELETE FROM account_freezes WHERE account_id = ?", accountId);
            jdbcTemplate.update("DELETE FROM ledger_accounts WHERE id = ?", accountId);
        }
        jdbcTemplate.update(
                "DELETE FROM idempotency_records WHERE scope IN (?, ?)",
                "transfer:" + aliceId, "transfer:" + bobId);
    }

    protected ResultActions transfer(long userId, String key, LedgerAccount from, LedgerAccount to, String amount)
            throws Exception {
        return mockMvc.perform(post("/api/transfers")
                .with(asCustomer(userId))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(from, to, amount)));
    }

    protected String body(LedgerAccount from, LedgerAccount to, String amount) {
        return objectMapper.writeValueAsString(Map.of(
                "fromAccountId", from.getId(),
                "toAccountNumber", to.getAccountNumber(),
                "amount", new BigDecimal(amount),
                "description", "Test transfer"));
    }

    protected static String key() {
        return "test-" + UUID.randomUUID();
    }

    /**
     * Uses {@code generate(randomSequence)}, not {@code generateNext()}: these tests commit, so
     * generateNext() would really use up numbers in ledger_test's sequence. A random sequence
     * near the top of the range still gives a valid number (correct check key) without touching it.
     */
    protected LedgerAccount createAccount(long ownerUserId) {
        long randomSequence = ThreadLocalRandom.current()
                .nextLong(9_000_000_000_000_000L, 9_999_999_999_999_999L);
        LedgerAccount account = accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generate(randomSequence),
                productRepository.findByCode("CURRENT").orElseThrow(),
                ownerUserId,
                "User " + ownerUserId + ".",
                Instant.now()));
        accountIds.add(account.getId());
        return account;
    }

    /** Puts money in through PostingService, the only class allowed to change a balance. */
    protected void deposit(LedgerAccount account, String amount) {
        long vaultId = accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
        postingService.post(new JournalEntryDraft(
                "DEPOSIT",
                "TEST",
                "transfer-test-" + UUID.randomUUID(),
                "MAD",
                null,
                List.of(
                        new PostingLine(vaultId, PostingDirection.DEBIT, new BigDecimal(amount)),
                        new PostingLine(account.getId(), PostingDirection.CREDIT, new BigDecimal(amount)))));
    }

    protected void freeze(LedgerAccount account) {
        jdbcTemplate.update(
                """
                INSERT INTO account_freezes (account_id, type, reason, created_by, created_at)
                VALUES (?, 'MANUAL', 'Test freeze', 7, ?)
                """,
                account.getId(),
                Timestamp.from(Instant.now()));
    }

    protected void assertBalance(LedgerAccount account, String expected) {
        assertDecimal(expected, jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?", BigDecimal.class, account.getId()));
    }

    protected static void assertDecimal(String expected, Object actual) {
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual),
                "expected " + expected + " but was " + actual);
    }

    protected Map<String, Object> transferRow(String reference) {
        return jdbcTemplate.queryForMap("SELECT * FROM transfers WHERE reference = ?", reference);
    }

    /** The newest transfer sent from this account (for outcomes that answer with an error body). */
    protected Map<String, Object> latestTransferFrom(LedgerAccount account) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM transfers WHERE from_account_id = ? ORDER BY id DESC LIMIT 1",
                account.getId());
    }

    protected int transfersFrom(LedgerAccount account) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transfers WHERE from_account_id = ?", Integer.class, account.getId());
    }

    protected JsonNode singleEvent(String eventType, Map<String, Object> transferRow) {
        List<JsonNode> events = events(eventType, transferRow);
        assertEquals(1, events.size(), "expected exactly one " + eventType + " event");
        return events.get(0);
    }

    protected List<JsonNode> events(String eventType, Map<String, Object> transferRow) {
        return jdbcTemplate.queryForList(
                        """
                        SELECT payload FROM outbox_events
                        WHERE event_type = ? AND aggregate_type = 'transfer' AND aggregate_id = ?
                        ORDER BY id
                        """,
                        String.class,
                        eventType,
                        transferRow.get("id").toString())
                .stream()
                .map(objectMapper::readTree)
                .toList();
    }

    protected int journalEntries(String reference) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_entries WHERE source = 'TRANSFER' AND source_ref = ?",
                Integer.class,
                reference);
    }

    protected int idempotencyRecords(long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_records WHERE scope = ?", Integer.class, "transfer:" + userId);
    }

    /**
     * The raw response body. Replays are compared as text, not as parsed JSON: parsed,
     * 300.00 and 300.0 are "equal", which once hid a replay that changed the amount's format.
     */
    protected static String text(ResultActions actions) throws Exception {
        return actions.andReturn().getResponse().getContentAsString();
    }

    protected static JsonNode read(ResultActions actions) throws Exception {
        return new ObjectMapper().readTree(actions.andReturn().getResponse().getContentAsString());
    }
}

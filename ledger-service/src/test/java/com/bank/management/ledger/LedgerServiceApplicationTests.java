package com.bank.management.ledger;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.bank.management.ledger.test.MockMvcErrorController;
import com.bank.management.ledger.test.SecurityTestController;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({MockMvcErrorController.class, SecurityTestController.class})
class LedgerServiceApplicationTests {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${server.port}")
    private int serverPort;

    @Test
    void contextLoads() {
    }

    /** DESIGN §3: ledger is 8082. 8080 belongs to the gateway, 8081 to auth-service. */
    @Test
    void runsOnPort8082() {
        org.assertj.core.api.Assertions.assertThat(serverPort).isEqualTo(8082);
    }

    @Test
    void adminEndpointRejectsRequestWithoutUserWithTheDocumentedBody() throws Exception {
        String correlationId = "ledger-401-test";
        mockMvc.perform(get("/test/admin").header(CorrelationIdFilter.HEADER_NAME, correlationId))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(CorrelationIdFilter.HEADER_NAME, correlationId))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.path").value("/test/admin"))
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andExpect(jsonPath("$.errors").isArray());
    }

    /**
     * Runs with the whole app, so GlobalExceptionHandler (which has a catch-all for Exception)
     * is loaded too. This proves a denied @PreAuthorize gives 403, not 500.
     */
    @Test
    void adminEndpointRejectsCustomerWithTheDocumentedBody() throws Exception {
        mockMvc.perform(get("/test/admin").with(asCustomer(15)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.path").value("/test/admin"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void adminEndpointAllowsAdmin() throws Exception {
        mockMvc.perform(get("/test/admin").with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(content().string("admin"));
    }

    @Test
    void commonWebErrorHandlerProducesTheDocumentedBody() throws Exception {
        String correlationId = "ledger-mockmvc-test";

        mockMvc.perform(get("/test/error").with(asCustomer(15)).header(CorrelationIdFilter.HEADER_NAME, correlationId))
                .andExpect(status().isNotFound())
                .andExpect(header().string(CorrelationIdFilter.HEADER_NAME, correlationId))
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Test resource was not found"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.path").value("/test/error"))
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void productsAndAccountsMigrationCreatesRequiredTables() {
        Integer tableCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = DATABASE()
                  AND table_name IN ('account_products', 'ledger_accounts', 'account_number_seq')
                """,
                Integer.class);

        org.junit.jupiter.api.Assertions.assertEquals(3, tableCount);

        Integer productForeignKeyCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.table_constraints
                WHERE constraint_schema = DATABASE()
                  AND table_name = 'ledger_accounts'
                  AND constraint_name = 'fk_acc_product'
                  AND constraint_type = 'FOREIGN KEY'
                """,
                Integer.class);

        org.junit.jupiter.api.Assertions.assertEquals(1, productForeignKeyCount);

        Integer uniqueProductCodeCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.table_constraints
                WHERE constraint_schema = DATABASE()
                  AND table_name = 'account_products'
                  AND constraint_type = 'UNIQUE'
                """,
                Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(1, uniqueProductCodeCount);

        org.junit.jupiter.api.Assertions.assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.update(
                        """
                        INSERT INTO account_products (
                            code, name, monthly_fee, annual_interest_rate,
                            default_overdraft_limit, default_daily_transfer_limit,
                            default_per_transfer_limit, max_accounts_per_user,
                            active, created_at, updated_at
                        ) VALUES (
                            'INVALID_LIMITS', 'Invalid Limits', 0, 0, 0,
                            100, 101, 1, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)
                        )
                        """));

        org.junit.jupiter.api.Assertions.assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.update(
                        "UPDATE account_number_seq SET next_value = 10000000000000000 WHERE id = 1"));

        Integer sequenceStart = jdbcTemplate.queryForObject(
                "SELECT next_value FROM account_number_seq WHERE id = 1",
                Integer.class);

        org.junit.jupiter.api.Assertions.assertEquals(1, sequenceStart);
    }

    /**
     * @Transactional: this test inserts a system account and a journal entry with plain SQL.
     * Without a rollback, every `mvn verify` left one more empty entry in ledger_test (found
     * by the "every journal entry is balanced" check in task 1.28). A failed INSERT inside the
     * transaction is fine on MySQL: only that one statement is undone, not the transaction.
     */
    @Test
    @Transactional
    void journalAndPostingsMigrationCreatesTablesAndRejectsZeroAmount() {
        Integer tableCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = DATABASE()
                  AND table_name IN ('journal_entries', 'postings')
                """,
                Integer.class);

        org.junit.jupiter.api.Assertions.assertEquals(2, tableCount);

        String reference = UUID.randomUUID().toString();
        Instant now = Instant.now();

        jdbcTemplate.update(
                """
                INSERT INTO ledger_accounts (
                    system_code, kind, type, currency, balance, overdraft_limit,
                    status, opened_at, created_at, updated_at
                ) VALUES (?, 'SYSTEM', 'ASSET', 'MAD', 0, 0, 'ACTIVE', ?, ?, ?)
                """,
                "TEST_" + UUID.randomUUID().toString().substring(0, 8),
                now,
                now,
                now);

        Long accountId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE system_code LIKE 'TEST_%' ORDER BY id DESC LIMIT 1",
                Long.class);

        jdbcTemplate.update(
                """
                INSERT INTO journal_entries (
                    reference, type, source, source_ref, currency, created_at
                ) VALUES (?, 'DEPOSIT', 'TEST', ?, 'MAD', ?)
                """,
                reference,
                UUID.randomUUID().toString(),
                now);

        Long entryId = jdbcTemplate.queryForObject(
                "SELECT id FROM journal_entries WHERE reference = ?",
                Long.class,
                reference);

        org.junit.jupiter.api.Assertions.assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.update(
                        """
                        INSERT INTO postings (
                            entry_id, account_id, direction, amount, balance_after, created_at
                        ) VALUES (?, ?, 'DEBIT', 0, NULL, ?)
                        """,
                        entryId,
                        accountId,
                        now));
    }

    @Test
    void operationsMigrationCreatesAllLedgerSupportTables() {
        Integer tableCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = DATABASE()
                  AND table_name IN (
                      'transfers',
                      'cash_operations',
                      'account_freezes',
                      'daily_balances',
                      'idempotency_records',
                      'reconciliation_runs',
                      'outbox_events',
                      'processed_events',
                      'audit_log',
                      'shedlock'
                  )
                """,
                Integer.class);

        org.junit.jupiter.api.Assertions.assertEquals(10, tableCount);
    }

    @Test
    void seedMigrationCreatesProductsSystemAccountsAndBalancedOpeningEntry() {
        Integer productCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM account_products
                WHERE code IN ('CURRENT', 'SAVINGS')
                """,
                Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(2, productCount);

        Integer systemAccountCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM ledger_accounts
                WHERE kind = 'SYSTEM'
                  AND system_code IN (
                      'OWNER_EQUITY_MAD',
                      'CASH_VAULT_MAD',
                      'FEE_INCOME_MAD',
                      'INTEREST_EXPENSE_MAD'
                  )
                  AND balance = 0
                """,
                Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(4, systemAccountCount);

        Integer openingEntryPostings = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM journal_entries entry
                JOIN postings posting ON posting.entry_id = entry.id
                WHERE entry.source = 'SEED'
                  AND entry.source_ref = 'OPENING_EQUITY'
                  AND posting.balance_after IS NULL
                """,
                Integer.class);
        org.junit.jupiter.api.Assertions.assertEquals(2, openingEntryPostings);

        java.math.BigDecimal openingBalanceDifference = jdbcTemplate.queryForObject(
                        """
                        SELECT SUM(CASE WHEN direction = 'DEBIT' THEN amount ELSE 0 END)
                             - SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE 0 END)
                        FROM journal_entries entry
                        JOIN postings posting ON posting.entry_id = entry.id
                        WHERE entry.source = 'SEED'
                          AND entry.source_ref = 'OPENING_EQUITY'
                        """,
                        java.math.BigDecimal.class);
        org.junit.jupiter.api.Assertions.assertEquals(
                0,
                openingBalanceDifference.compareTo(java.math.BigDecimal.ZERO),
                "The opening entry must have equal debits and credits");
    }
}

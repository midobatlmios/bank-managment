package com.bank.management.ledger.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.management.ledger.account.LedgerAccount;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Checks the test helpers themselves (task 2.1). Not @Transactional: the builder and the reset
 * must work with data that is really committed, like in the transfer and cash tests.
 */
@SpringBootTest
@ActiveProfiles("test")
class TestInfrastructureTest {
    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void withBalanceCreatesTheMoneyThroughOneBalancedDepositEntry() {
        LedgerAccount account = testAccounts.aCustomerAccount().ownedBy(42).withBalance(500).create();

        assertDecimal("500.00", account.getBalance());
        assertEquals(42L, account.getOwnerUserId());
        List<Map<String, Object>> postings = jdbcTemplate.queryForList(
                """
                SELECT p.account_id, p.direction, p.amount, p.balance_after, e.type
                FROM postings p JOIN journal_entries e ON e.id = p.entry_id
                WHERE p.entry_id = (SELECT entry_id FROM postings WHERE account_id = ?)
                ORDER BY p.direction
                """,
                account.getId());
        assertEquals(2, postings.size(), "one entry, two lines: vault and customer");
        assertEquals("DEPOSIT", postings.get(0).get("type"));
        assertEquals("CREDIT", postings.get(0).get("direction"));
        assertEquals(account.getId(), ((Number) postings.get(0).get("account_id")).longValue());
        assertDecimal("500.00", postings.get(0).get("balance_after"));
        assertEquals("DEBIT", postings.get(1).get("direction"));
        assertEquals(vaultId(), ((Number) postings.get(1).get("account_id")).longValue());
        assertDecimal("500.00", postings.get(1).get("amount"));
    }

    @Test
    void negativeBalanceIsMadeWithAWithdrawalInsideTheOverdraft() {
        LedgerAccount account = testAccounts.aCustomerAccount().withBalance("-200.00").create();

        assertDecimal("-200.00", account.getBalance());
        assertEquals("WITHDRAWAL", jdbcTemplate.queryForObject(
                """
                SELECT e.type FROM journal_entries e JOIN postings p ON p.entry_id = e.id
                WHERE p.account_id = ?
                """,
                String.class,
                account.getId()));
    }

    @Test
    void builderAppliesProductAndLimitsAndZeroBalanceMeansNoEntry() {
        LedgerAccount account = testAccounts.aCustomerAccount()
                .withProduct("SAVINGS")
                .withDailyTransferLimit("1000.00")
                .withPerTransferLimit("300.00")
                .withOverdraftLimit("50.00")
                .create();

        assertEquals("SAVINGS", jdbcTemplate.queryForObject(
                """
                SELECT p.code FROM account_products p JOIN ledger_accounts a ON a.product_id = p.id
                WHERE a.id = ?
                """,
                String.class,
                account.getId()));
        assertDecimal("1000.00", account.getDailyTransferLimit());
        assertDecimal("300.00", account.getPerTransferLimit());
        assertDecimal("50.00", account.getOverdraftLimit());
        assertDecimal("0.00", account.getBalance());
        assertEquals(0, count("SELECT COUNT(*) FROM postings WHERE account_id = ?", account.getId()));
    }

    @Test
    void resetLeavesOnlyTheSeedData() throws Exception {
        testAccounts.aCustomerAccount().withBalance(500).create();
        jdbcTemplate.update(
                "INSERT INTO audit_log (actor_id, action, target_type, target_id, created_at) "
                        + "VALUES (1, 'RESET_TEST', 'TEST', 'x', UTC_TIMESTAMP(6))");

        CleanDatabaseListener.reset(flyway);

        assertEquals(2, count("SELECT COUNT(*) FROM account_products"));
        assertEquals(0, count("SELECT COUNT(*) FROM ledger_accounts WHERE kind = 'CUSTOMER'"));
        assertEquals(4, count("SELECT COUNT(*) FROM ledger_accounts WHERE kind = 'SYSTEM'"));
        assertEquals(1, count("SELECT COUNT(*) FROM journal_entries"), "only the opening equity entry");
        assertEquals(2, count("SELECT COUNT(*) FROM postings"));
        assertEquals(0, count("SELECT COUNT(*) FROM audit_log"));
    }

    @Test
    void resetRefusesAnySchemaThatIsNotATestSchema() {
        CleanDatabaseListener.requireTestSchemaName("ledger_test");

        assertThrows(IllegalStateException.class, () -> CleanDatabaseListener.requireTestSchemaName("ledger_db"));
        assertThrows(IllegalStateException.class, () -> CleanDatabaseListener.requireTestSchemaName(null));
    }

    private long vaultId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE system_code = 'CASH_VAULT_MAD'", Long.class);
    }

    private int count(String sql, Object... parameters) {
        return jdbcTemplate.queryForObject(sql, Integer.class, parameters);
    }

    private static void assertDecimal(String expected, Object actual) {
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual),
                "expected " + expected + " but was " + actual);
    }
}

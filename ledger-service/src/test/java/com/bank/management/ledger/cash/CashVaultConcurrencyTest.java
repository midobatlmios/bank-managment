package com.bank.management.ledger.cash;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.test.ConcurrentRunner;
import com.bank.management.ledger.test.ConcurrentRunner.Results;
import com.bank.management.ledger.test.TestAccounts;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Concurrency test 5 (DESIGN §13): no system-account bottleneck.
 *
 * <p>Every cash deposit posts "debit CASH_VAULT_MAD, credit customer". If the vault row were
 * locked (or its balance updated) by each deposit, all the bank's cash desks would wait in a
 * single queue. DESIGN §4 says system accounts are never locked and have no cached balance:
 * their postings are just inserted, and the balance is computed from them when needed.
 *
 * <p><b>How the test proves "nobody waits on the vault".</b> While the 50 deposits run, the
 * test itself keeps a <i>shared</i> lock on the vault row ({@code SELECT ... FOR SHARE}, in
 * its own transaction that stays open). Shared locks don't block each other, so inserting a
 * posting (whose foreign key takes a shared lock on the vault) is fine. But anything that
 * wants to <i>write</i> the vault row ({@code FOR UPDATE}, {@code UPDATE ... SET balance})
 * would have to wait for our lock, and the runner's timeout would fail the test and name
 * the stuck deposit. So "all 50 finish while we hold the lock" means none of them needed it.
 *
 * <p><b>What it found.</b> PostingService passed the vault's id to its
 * {@code FOR UPDATE ... WHERE id IN (...) AND kind = 'CUSTOMER'} query. InnoDB locks a row
 * when it reads it, before the {@code kind} filter drops it, so every deposit asked for an
 * exclusive lock on the vault and waited for the previous deposit to commit. Fixed with
 * {@code SystemAccountIds}: system accounts are left out of the lock query (DESIGN §4).
 *
 * <p>The tests are not committed in a test-wide transaction, for the same reason as the
 * transfer tests: each deposit really commits.
 */
@SpringBootTest
@ActiveProfiles("test")
class CashVaultConcurrencyTest {
    private static final int DEPOSITS = 50;
    private static final long EMPLOYEE_ID = 201;

    @Autowired
    private CashOperationService cashOperationService;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @RepeatedTest(10)
    void parallelDepositsNeverWaitOnTheVault() throws Exception {
        long firstOwner = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        List<LedgerAccount> accounts = new ArrayList<>();
        for (int i = 0; i < DEPOSITS; i++) {
            accounts.add(testAccounts.aCustomerAccount().ownedBy(firstOwner + i).create());
        }
        BigDecimal vaultBefore = computedVaultBalance();
        Map<String, Object> vaultRowBefore = vaultRow();

        Results<CashOperationResult> results;
        // A separate connection, so our shared lock lives outside the deposits' transactions.
        try (Connection lockHolder = dataSource.getConnection()) {
            lockHolder.setAutoCommit(false);
            try (Statement statement = lockHolder.createStatement();
                    // SELECT *, not SELECT id: "SELECT id ... WHERE system_code = ?" is answered from
                    // the system_code index alone (it contains the id), so InnoDB would lock only
                    // that index entry and NOT the row itself. A "FOR UPDATE ... WHERE id = ?"
                    // would then go straight through. Found when the mutation check (a deposit
                    // that write-locks the vault) still passed. SELECT * must read the row, so
                    // both the index entry and the row get our shared lock.
                    ResultSet vault = statement.executeQuery(
                            "SELECT * FROM ledger_accounts WHERE system_code = 'CASH_VAULT_MAD' FOR SHARE")) {
                vault.next();
                assertVaultCannotBeWriteLocked();

                // 30 s: far shorter than MySQL's lock wait timeout (50 s), so a deposit that
                // waits for the vault shows up as a stuck task, with its stack, not as a
                // "lock wait timeout" error that could be mistaken for something else.
                results = ConcurrentRunner.run(DEPOSITS, Duration.ofSeconds(30), index -> {
                    signInAsEmployee();
                    try {
                        return cashOperationService.deposit("vault-" + UUID.randomUUID(),
                                new CashOperationRequest(accounts.get(index).getId(), amount(index)));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
            } finally {
                lockHolder.rollback(); // release the shared lock
            }
        }

        assertEquals(List.of(), results.errors(), "every deposit must succeed");
        results.values().forEach(result -> assertEquals(201, result.httpStatus()));

        // Each customer got exactly their deposit (their cached balance is exact)...
        for (int i = 0; i < DEPOSITS; i++) {
            assertDecimal(amount(i), jdbcTemplate.queryForObject(
                    "SELECT balance FROM ledger_accounts WHERE id = ?", BigDecimal.class, accounts.get(i).getId()));
        }
        // ...and the vault's computed balance went up by the total, exactly.
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < DEPOSITS; i++) {
            total = total.add(amount(i));
        }
        assertDecimal(vaultBefore.add(total), computedVaultBalance());

        // The vault row itself was never written: same version, same (unused) balance column.
        assertEquals(vaultRowBefore, vaultRow(), "no deposit may update the vault row");
        // System postings carry no running balance (§4): balance_after stays NULL.
        assertNull(jdbcTemplate.queryForObject(
                """
                SELECT MAX(p.balance_after) FROM postings p
                JOIN ledger_accounts a ON a.id = p.account_id
                WHERE a.system_code = 'CASH_VAULT_MAD'
                """,
                BigDecimal.class));
    }

    /**
     * Checks the test's own setup: while we hold the shared lock, a write lock on the vault
     * from any other connection must be refused. NOWAIT makes MySQL refuse at once instead
     * of waiting. Without this check, a lock that silently wasn't held would make the main
     * test pass for the wrong reason.
     */
    private void assertVaultCannotBeWriteLocked() throws Exception {
        long vaultId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger_accounts WHERE system_code = 'CASH_VAULT_MAD'", Long.class);
        // Both ways in: by primary key (what JPA uses) and by the system_code index.
        for (String writeLock : List.of(
                "SELECT id FROM ledger_accounts WHERE id = " + vaultId + " FOR UPDATE NOWAIT",
                "SELECT id FROM ledger_accounts WHERE system_code = 'CASH_VAULT_MAD' FOR UPDATE NOWAIT")) {
            try (Connection other = dataSource.getConnection()) {
                other.setAutoCommit(false);
                try (Statement statement = other.createStatement()) {
                    SQLException refused = assertThrows(SQLException.class, () -> statement.executeQuery(writeLock),
                            "our shared lock on the vault must block: " + writeLock);
                    assertEquals(3572, refused.getErrorCode(), refused.getMessage()); // ER_LOCK_NOWAIT
                } finally {
                    other.rollback();
                }
            }
        }
    }

    /** 100.00, 100.01, ... so that a lost or doubled deposit changes the total. */
    private static BigDecimal amount(int index) {
        return new BigDecimal("100.00").add(BigDecimal.valueOf(index, 2));
    }

    /** Cash runs at the desk: an employee is signed in (the service reads the current user). */
    private static void signInAsEmployee() {
        CurrentUser employee = new CurrentUser(EMPLOYEE_ID, Set.of("EMPLOYEE"));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                employee, null, Set.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE"))));
    }

    /** The vault is an ASSET: its balance is debits minus credits, computed from postings. */
    private BigDecimal computedVaultBalance() {
        return jdbcTemplate.queryForObject(
                """
                SELECT COALESCE(SUM(CASE p.direction WHEN 'DEBIT' THEN p.amount ELSE -p.amount END), 0)
                FROM postings p JOIN ledger_accounts a ON a.id = p.account_id
                WHERE a.system_code = 'CASH_VAULT_MAD'
                """,
                BigDecimal.class);
    }

    private Map<String, Object> vaultRow() {
        return jdbcTemplate.queryForMap(
                "SELECT version, balance, updated_at FROM ledger_accounts WHERE system_code = 'CASH_VAULT_MAD'");
    }

    private static void assertDecimal(BigDecimal expected, BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), "expected " + expected + " but was " + actual);
    }
}

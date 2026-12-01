package com.bank.management.ledger.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The account's own rules, without a database. */
class LedgerAccountTest {
    private static final Instant OPENED = Instant.parse("2026-01-01T10:00:00Z");
    private static final Instant LATER = Instant.parse("2026-02-01T10:00:00Z");

    @Test
    void newAccountCopiesTheProductLimitsAndStartsEmpty() {
        LedgerAccount account = customerAccount();

        assertEquals(AccountKind.CUSTOMER, account.getKind());
        assertEquals(AccountType.LIABILITY, account.getType());
        assertEquals(AccountStatus.ACTIVE, account.getStatus());
        assertEquals("MAD", account.getCurrency());
        assertEquals(0, BigDecimal.ZERO.compareTo(account.getBalance()));
        assertEquals(new BigDecimal("1000.00"), account.getOverdraftLimit());
        assertEquals(new BigDecimal("5000.00"), account.getDailyTransferLimit());
        assertEquals(new BigDecimal("2000.00"), account.getPerTransferLimit());
        assertEquals(OPENED, account.getOpenedAt());
        assertEquals(OPENED, account.getCreatedAt());
        assertNull(account.getClosedAt());
        assertNull(account.getSystemCode());
    }

    @Test
    void postedBalanceUpdatesBalanceAndTimestamp() {
        LedgerAccount account = customerAccount();

        account.applyPostedBalance(new BigDecimal("-250.00"), LATER);

        assertEquals(new BigDecimal("-250.00"), account.getBalance());
        assertEquals(LATER, account.getUpdatedAt());
    }

    /** Copying limits from the product happens once, at opening; changing them later is per account. */
    @Test
    void changeLimitsMayLowerTheOverdraftBelowANegativeBalance() {
        LedgerAccount account = customerAccount();
        account.applyPostedBalance(new BigDecimal("-500.00"), OPENED);

        account.changeLimits(new BigDecimal("100.00"), new BigDecimal("50.00"), new BigDecimal("0.00"), LATER);

        assertEquals(new BigDecimal("100.00"), account.getDailyTransferLimit());
        assertEquals(new BigDecimal("50.00"), account.getPerTransferLimit());
        assertEquals(new BigDecimal("0.00"), account.getOverdraftLimit());
        assertEquals(new BigDecimal("-500.00"), account.getBalance(), "nothing is taken back");
        assertEquals(LATER, account.getUpdatedAt());
    }

    @Test
    void closeSetsStatusAndDate() {
        LedgerAccount account = customerAccount();

        account.close(LATER);

        assertEquals(AccountStatus.CLOSED, account.getStatus());
        assertEquals(LATER, account.getClosedAt());
        assertEquals(LATER, account.getUpdatedAt());
    }

    /**
     * System accounts (vault, equity…) have no cached balance (DESIGN §4): their balance is always
     * computed from postings. So nothing may set one, change their limits or close them.
     */
    @Test
    void systemAccountsRefuseCustomerOperations() {
        LedgerAccount vault = customerAccount();
        ReflectionTestUtils.setField(vault, "kind", AccountKind.SYSTEM);

        assertThrows(IllegalStateException.class, () -> vault.applyPostedBalance(BigDecimal.TEN, LATER));
        assertThrows(IllegalStateException.class,
                () -> vault.changeLimits(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, LATER));
        assertThrows(IllegalStateException.class, () -> vault.close(LATER));
        assertEquals(AccountStatus.ACTIVE, vault.getStatus());
    }

    private static LedgerAccount customerAccount() {
        AccountProduct current = new AccountProduct(
                "CURRENT",
                "Current Account",
                new BigDecimal("20.00"),
                new BigDecimal("0.00"),
                new BigDecimal("1000.00"),
                new BigDecimal("5000.00"),
                new BigDecimal("2000.00"),
                1,
                true,
                OPENED);
        return new LedgerAccount("127001000000000000000109", current, 42L, "Alice A.", OPENED);
    }
}

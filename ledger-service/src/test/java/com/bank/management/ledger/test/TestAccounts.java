package com.bank.management.ledger.test;

import com.bank.management.ledger.account.AccountNumberGenerator;
import com.bank.management.ledger.account.AccountProductRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Test data builder for customer accounts:
 *
 * <pre>
 * LedgerAccount alice = accounts.aCustomerAccount().ownedBy(42).withBalance("500.00").create();
 * </pre>
 *
 * <p>The money is never written with SQL. {@code withBalance} posts a real, balanced journal
 * entry through {@link PostingService} (CASH_VAULT_MAD on the other side), exactly like a cash
 * deposit does. So the account's cached balance, its postings and their {@code balance_after}
 * all agree, and the reconciliation (§8.7) stays OK. Writing {@code UPDATE ledger_accounts SET
 * balance = 500} instead would create money from nowhere and break the books on purpose.
 *
 * <p>Why not go through the cash desk API? That flow needs a teller, an idempotency key and a
 * four-eyes approval above a threshold. Those are what the cash tests check; other tests only
 * need "an account with 500 MAD in it".
 *
 * <p>Works with and without a test transaction: inside an {@code @Transactional} test
 * everything is rolled back; in a committing test it stays until the next class's reset
 * ({@link CleanDatabaseListener}).
 */
@Component
@Profile("test")
public class TestAccounts {
    private final AccountProductRepository productRepository;
    private final LedgerAccountRepository accountRepository;
    private final AccountNumberGenerator accountNumberGenerator;
    private final PostingService postingService;
    private final Clock clock;

    public TestAccounts(
            AccountProductRepository productRepository,
            LedgerAccountRepository accountRepository,
            AccountNumberGenerator accountNumberGenerator,
            PostingService postingService,
            Clock clock) {
        this.productRepository = productRepository;
        this.accountRepository = accountRepository;
        this.accountNumberGenerator = accountNumberGenerator;
        this.postingService = postingService;
        this.clock = clock; // the TestClock: a pinned time also pins "opened at"
    }

    public Builder aCustomerAccount() {
        return new Builder();
    }

    /** Puts money in: CASH_VAULT_MAD debit, customer credit. Same shape as a cash deposit. */
    public void deposit(LedgerAccount account, String amount) {
        move(vaultId(), account.getId(), new BigDecimal(amount));
    }

    /** Takes money out: customer debit, CASH_VAULT_MAD credit. Same shape as a cash withdrawal. */
    public void withdraw(LedgerAccount account, String amount) {
        move(account.getId(), vaultId(), new BigDecimal(amount));
    }

    /** Reads the account again from the database, so the balance is the committed one. */
    public LedgerAccount reload(LedgerAccount account) {
        return accountRepository.findById(account.getId()).orElseThrow();
    }

    private void move(long debitAccountId, long creditAccountId, BigDecimal amount) {
        String type = debitAccountId == vaultId() ? "DEPOSIT" : "WITHDRAWAL";
        postingService.post(new JournalEntryDraft(
                type,
                "TEST",
                "test-data-" + UUID.randomUUID(),
                "MAD",
                "Test data " + type.toLowerCase(),
                List.of(
                        new PostingLine(debitAccountId, PostingDirection.DEBIT, amount),
                        new PostingLine(creditAccountId, PostingDirection.CREDIT, amount))));
    }

    private long vaultId() {
        return accountRepository.findBySystemCode("CASH_VAULT_MAD").orElseThrow().getId();
    }

    public final class Builder {
        private long ownerUserId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        private String ownerDisplayName;
        private String productCode = "CURRENT";
        private BigDecimal balance = BigDecimal.ZERO;
        private BigDecimal dailyTransferLimit;
        private BigDecimal perTransferLimit;
        private BigDecimal overdraftLimit;

        private Builder() {
        }

        public Builder ownedBy(long userId) {
            this.ownerUserId = userId;
            return this;
        }

        public Builder named(String displayName) {
            this.ownerDisplayName = displayName;
            return this;
        }

        public Builder withProduct(String code) {
            this.productCode = code;
            return this;
        }

        /** A negative balance is made with a withdrawal, so it must fit in the overdraft. */
        public Builder withBalance(String amount) {
            this.balance = new BigDecimal(amount);
            return this;
        }

        public Builder withBalance(long amount) {
            return withBalance(Long.toString(amount));
        }

        public Builder withDailyTransferLimit(String amount) {
            this.dailyTransferLimit = new BigDecimal(amount);
            return this;
        }

        public Builder withPerTransferLimit(String amount) {
            this.perTransferLimit = new BigDecimal(amount);
            return this;
        }

        public Builder withOverdraftLimit(String amount) {
            this.overdraftLimit = new BigDecimal(amount);
            return this;
        }

        /** Saves the account, puts the balance in through PostingService, and returns it fresh. */
        public LedgerAccount create() {
            Instant now = Instant.now(clock);
            LedgerAccount account = new LedgerAccount(
                    accountNumberGenerator.generateNext(),
                    productRepository.findByCode(productCode).orElseThrow(),
                    ownerUserId,
                    ownerDisplayName != null ? ownerDisplayName : "User " + ownerUserId + ".",
                    now);
            if (dailyTransferLimit != null || perTransferLimit != null || overdraftLimit != null) {
                account.changeLimits(
                        dailyTransferLimit != null ? dailyTransferLimit : account.getDailyTransferLimit(),
                        perTransferLimit != null ? perTransferLimit : account.getPerTransferLimit(),
                        overdraftLimit != null ? overdraftLimit : account.getOverdraftLimit(),
                        now);
            }
            account = accountRepository.saveAndFlush(account);

            int sign = balance.signum();
            if (sign > 0) {
                deposit(account, balance.toPlainString());
            } else if (sign < 0) {
                withdraw(account, balance.negate().toPlainString());
            }
            return reload(account);
        }
    }
}

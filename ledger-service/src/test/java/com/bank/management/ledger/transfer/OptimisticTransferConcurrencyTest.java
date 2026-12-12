package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.test.ConcurrentRunner;
import com.bank.management.ledger.test.ConcurrentRunner.Results;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.test.context.TestPropertySource;

/**
 * Task 6.7.4: concurrency tests 1 to 4 again (inherited, see {@link TransferConcurrencyTest} for what each
 * one proves), with {@code banking.transfer.locking=optimistic}: no {@code FOR UPDATE}, the version check
 * and up to 5 tries instead (DESIGN §8.5 "Optimistic mode"). Plus one test only this mode needs.
 */
@TestPropertySource(properties = "banking.transfer.locking=optimistic")
class OptimisticTransferConcurrencyTest extends TransferConcurrencyTest {

    /**
     * Mixing both ways. Optimistic transfers (no lock, version check) run at the same moment as deposits
     * and withdrawals on the same accounts, which always lock ({@code FOR UPDATE} in PostingService).
     * Every way through must notice the others: the total of all balances changes by exactly the cash
     * that went in and out, no balance goes below zero (overdraft 0), the cached balances match the
     * postings, and nothing fails except for a business reason or ACCOUNT_BUSY (no deadlock escapes).
     */
    @RepeatedTest(3)
    void optimisticTransfersAndLockingCashOperationsMixSafely() {
        int accountCount = 10;
        int transferThreads = 30;
        int cashThreads = 10;
        int stepsPerThread = 30;
        long firstUserId = newUserId();
        List<LedgerAccount> accounts = new ArrayList<>();
        for (int i = 0; i < accountCount; i++) {
            accounts.add(testAccounts.aCustomerAccount()
                    .ownedBy(firstUserId + i)
                    .withOverdraftLimit("0.00")
                    .withDailyTransferLimit("1000000.00")
                    .withBalance("100.00")
                    .create());
        }
        BigDecimal totalBefore = totalBalance(accounts);
        long seed = ThreadLocalRandom.current().nextLong();

        // Each task returns the net cash it put in (deposits minus withdrawals that went through).
        Results<BigDecimal> results = ConcurrentRunner.run(transferThreads + cashThreads, index -> {
            Random random = new Random(seed + index);
            BigDecimal netCash = BigDecimal.ZERO;
            for (int i = 0; i < stepsPerThread; i++) {
                int from = random.nextInt(accountCount);
                BigDecimal amount = BigDecimal.valueOf(100 + random.nextInt(2_901), 2); // 1.00–30.00
                try {
                    if (index < transferThreads) {
                        int to = (from + 1 + random.nextInt(accountCount - 1)) % accountCount;
                        transferService.create(firstUserId + from, key(),
                                request(accounts.get(from), accounts.get(to), amount.toPlainString()));
                    } else if (random.nextBoolean()) {
                        testAccounts.deposit(accounts.get(from), amount.toPlainString());
                        netCash = netCash.add(amount);
                    } else {
                        testAccounts.withdraw(accounts.get(from), amount.toPlainString());
                        netCash = netCash.subtract(amount);
                    }
                } catch (BusinessException failure) {
                    if (failure.getErrorCode() != ErrorCode.INSUFFICIENT_FUNDS
                            && failure.getErrorCode() != ErrorCode.ACCOUNT_BUSY) {
                        throw failure;
                    }
                }
            }
            return netCash;
        });

        assertEquals(List.of(), results.errors(), "seed " + seed + ": no deadlock or other error is allowed");
        BigDecimal netCash = results.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, totalBefore.add(netCash).compareTo(totalBalance(accounts)),
                "seed " + seed + ": balances must change by exactly the cash in and out");
        accounts.forEach(account -> assertTrue(
                balanceOf(account).signum() >= 0, "no overdraft was allowed, seed " + seed));
        assertCachedBalancesMatchPostings(accounts);
    }
}

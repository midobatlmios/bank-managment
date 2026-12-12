package com.bank.management.ledger.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.test.ConcurrentRunner;
import com.bank.management.ledger.test.ConcurrentRunner.Outcome;
import com.bank.management.ledger.test.ConcurrentRunner.Results;
import java.util.Set;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

/**
 * Concurrency tests 1 to 4 (DESIGN §13): many transfers at the same moment, on a real MySQL.
 *
 * <p>The tests call {@link TransferService} directly instead of going through HTTP. That is
 * the same code path a request takes after the controller (idempotency, pre-checks, fraud,
 * then the locked money transaction), and a Spring service is safe to call from many threads.
 *
 * <p>A race bug usually does not show up every time, so one green run proves little. Task 2.5
 * (tests 1-2) and task 2.6 (tests 3-4) were accepted with 10 runs in a row of each test. In the
 * normal build, tests 1, 3 and 4 still repeat 10 times (2 s or less each) and test 2
 * repeats 3 times (about 16 s each; before the deadlock
 * fix it failed on every single run, so 3 is plenty). To repeat test 2 ten times, change its
 * {@code @RepeatedTest} value and run {@code mvn -pl ledger-service -am test
 * -Dtest=TransferConcurrencyTest -Dsurefire.failIfNoSpecifiedTests=false}.
 *
 * <p>Task 6.7.4: {@link OptimisticTransferConcurrencyTest} runs the same tests with
 * {@code banking.transfer.locking=optimistic}. There a transfer may also give up with
 * {@code 409 ACCOUNT_BUSY} after 5 lost tries, so the exact counts ("50 and 50") can't be promised.
 * What must hold in both modes is checked in both: never more than the money or the limit allows, a
 * business refusal only once that limit was really reached, balances that match what completed, and
 * no other error. Pessimistic mode must still give the exact counts, with no ACCOUNT_BUSY at all.
 */
class TransferConcurrencyTest extends TransferTestSupport {
    static final String BUSY = "ACCOUNT_BUSY";

    @Autowired
    protected TransferService transferService;

    @Value("${banking.transfer.locking}")
    private String locking;

    protected boolean optimistic() {
        return TransferLocking.fromSetting(locking) == TransferLocking.OPTIMISTIC;
    }

    /**
     * Test 1, no overspend. A has 500.00 and no overdraft; 100 threads each send 10.00 to B.
     *
     * <p>Without the row lock, two threads could both read "500.00", both decide "enough
     * money", and both post: more than 500.00 would leave A. With {@code SELECT ... FOR
     * UPDATE}, each transfer waits for the previous one to commit and then sees the new
     * balance. So exactly 50 succeed and the other 50 fail with INSUFFICIENT_FUNDS.
     */
    @RepeatedTest(10)
    void noOverspend() {
        long ownerId = newUserId();
        LedgerAccount source = testAccounts.aCustomerAccount()
                .ownedBy(ownerId).withOverdraftLimit("0.00").withBalance("500.00").create();
        LedgerAccount target = testAccounts.aCustomerAccount().ownedBy(ownerId + 1).create();
        TransferRequest request = request(source, target, "10.00");

        Results<TransferResult> results = ConcurrentRunner.run(100,
                index -> transferService.create(ownerId, key(), request));

        Map<String, Long> outcomes = results.countBy(TransferConcurrencyTest::describe);
        long completed = assertOutcomes(outcomes, 100, 50, "INSUFFICIENT_FUNDS", results);
        assertBalance(source, BigDecimal.valueOf(500 - 10 * completed) + ".00");
        assertBalance(target, BigDecimal.valueOf(10 * completed) + ".00");
        // The transfers table tells the same story as the answers (ACCOUNT_BUSY leaves no row).
        assertEquals(rows(completed, outcomes.getOrDefault("INSUFFICIENT_FUNDS", 0L)), transferStatusesFrom(source));
        assertCachedBalancesMatchPostings(List.of(source, target));
    }

    /**
     * Test 2, money is conserved. 20 accounts, 50 threads, 2,000 random transfers in both
     * directions (A→B and B→A happen at the same time).
     *
     * <p>Two transfers that lock the same two accounts in opposite order (A then B, B then
     * A) can deadlock: each waits for the lock the other holds. MySQL would then kill one with
     * "Deadlock found". Our transaction always locks both accounts by ascending id, so the
     * order is the same for everyone and a deadlock can't happen. The test checks that every
     * transfer either completes or fails for a business reason (not enough money), never with
     * a database error, and that no money was created or lost.
     *
     * <p>Balances start low (100.00, no overdraft) on purpose, so many transfers fail with
     * INSUFFICIENT_FUNDS: the rollback path runs under contention too.
     */
    @RepeatedTest(3)
    void moneyIsConserved() {
        int accountCount = 20;
        int threads = 50;
        int transfersPerThread = 40; // 50 × 40 = 2,000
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

        Results<int[]> results = ConcurrentRunner.run(threads, index -> {
            // One Random per thread, from a printed seed: the same transfers can be replayed.
            Random random = new Random(seed + index);
            int[] completedAndFailed = new int[3]; // completed, INSUFFICIENT_FUNDS, ACCOUNT_BUSY
            for (int i = 0; i < transfersPerThread; i++) {
                int from = random.nextInt(accountCount);
                int to = (from + 1 + random.nextInt(accountCount - 1)) % accountCount; // never `from`
                String amount = BigDecimal.valueOf(100 + random.nextInt(4_901), 2).toPlainString(); // 1.00–50.00
                try {
                    transferService.create(firstUserId + from, key(),
                            request(accounts.get(from), accounts.get(to), amount));
                    completedAndFailed[0]++;
                } catch (BusinessException failure) {
                    if (failure.getErrorCode() == ErrorCode.ACCOUNT_BUSY && optimistic()) {
                        completedAndFailed[2]++;
                    } else if (failure.getErrorCode() == ErrorCode.INSUFFICIENT_FUNDS) {
                        completedAndFailed[1]++;
                    } else {
                        throw failure;
                    }
                }
            }
            return completedAndFailed;
        });

        assertEquals(List.of(), results.errors(), "seed " + seed + ": no deadlock or other error is allowed");
        int completed = results.values().stream().mapToInt(counts -> counts[0]).sum();
        int failed = results.values().stream().mapToInt(counts -> counts[1]).sum();
        int busy = results.values().stream().mapToInt(counts -> counts[2]).sum();
        assertEquals(2_000, completed + failed + busy);
        assertTrue(completed > 0 && failed > 0, "both paths should run: " + completed + " completed, "
                + failed + " failed (seed " + seed + ")");

        assertEquals(0, totalBefore.compareTo(totalBalance(accounts)),
                "seed " + seed + ": the sum of all balances must not change");
        accounts.forEach(account -> assertTrue(
                balanceOf(account).signum() >= 0, "no overdraft was allowed, seed " + seed));
        assertCachedBalancesMatchPostings(accounts);
        assertEquals(completed, countTransfers(accounts, "COMPLETED"));
        assertEquals(failed, countTransfers(accounts, "FAILED"));
    }

    /**
     * Test 3, idempotency under a race. 20 threads send the <i>same</i> request with the
     * <i>same</i> Idempotency-Key at the same moment (a client that retried too eagerly).
     *
     * <p>All 20 pass the "seen this key?" check, because nothing is stored yet. So all 20 go
     * on to the money transaction, and they queue on the account lock. The first one moves
     * the money and inserts the idempotency record. Each later one gets "duplicate key" on
     * that record, rolls back everything it did, and returns the stored answer instead.
     *
     * <p>Alice has exactly 100.00 and sends 100.00. So the later ones first fail with "not
     * enough money", try to save a FAILED transfer, and only <i>then</i> hit the duplicate key.
     * They must still answer with the first request's 201, not with a 422 of their own.
     */
    @RepeatedTest(10)
    void sameKeyRaceMovesMoneyOnceAndGivesEveryoneTheSameAnswer() {
        long ownerId = newUserId();
        LedgerAccount source = testAccounts.aCustomerAccount()
                .ownedBy(ownerId).withOverdraftLimit("0.00").withBalance("100.00").create();
        LedgerAccount target = testAccounts.aCustomerAccount().ownedBy(ownerId + 1).create();
        TransferRequest request = request(source, target, "100.00");
        String sameKey = key();

        Results<TransferResult> results = ConcurrentRunner.run(20,
                index -> transferService.create(ownerId, sameKey, request));

        assertEquals(20, results.successCount(), () -> "every racer gets the stored 201, errors: " + results.errors());
        // "Identical" as the client would see it: same status and the same JSON, byte for byte.
        Set<String> answers = results.values().stream()
                .map(result -> result.httpStatus() + " " + objectMapper.writeValueAsString(result.body()))
                .collect(Collectors.toSet());
        assertEquals(1, answers.size(), () -> "different answers: " + answers);
        assertEquals(201, results.values().get(0).httpStatus());

        assertEquals(1, transferJournalEntriesTouching(source), "exactly one journal entry");
        assertEquals(Map.of("COMPLETED", 1L), transferStatusesFrom(source), "no extra FAILED row was kept");
        assertEquals(1, idempotencyRecords(ownerId));
        assertBalance(source, "0.00");
        assertBalance(target, "100.00");
    }

    /**
     * Test 4, daily limit under a race. Limit 1,000.00, 20 parallel transfers of 100.00 (each
     * with its own key). Exactly 10 may complete; the other 10 fail with DAILY_LIMIT_EXCEEDED.
     *
     * <p>The limit check sums today's transfers. It is only right if that sum sees every
     * transfer committed while we were waiting for the lock. That needs two things (§5.2): the
     * check runs <i>after</i> the lock, and the transaction is READ COMMITTED. Under REPEATABLE
     * READ with a read before the lock, the sum comes from an old snapshot and more than 10
     * get through (see docs/results/isolation-experiment.md).
     */
    @RepeatedTest(10)
    void dailyLimitRaceLetsExactlyTenThrough() {
        long ownerId = newUserId();
        LedgerAccount source = testAccounts.aCustomerAccount()
                .ownedBy(ownerId).withDailyTransferLimit("1000.00").withBalance("5000.00").create();
        LedgerAccount target = testAccounts.aCustomerAccount().ownedBy(ownerId + 1).create();
        TransferRequest request = request(source, target, "100.00");

        Results<TransferResult> results = ConcurrentRunner.run(20,
                index -> transferService.create(ownerId, key(), request));

        Map<String, Long> outcomes = results.countBy(TransferConcurrencyTest::describe);
        long completed = assertOutcomes(outcomes, 20, 10, "DAILY_LIMIT_EXCEEDED", results);
        assertEquals(rows(completed, outcomes.getOrDefault("DAILY_LIMIT_EXCEEDED", 0L)), transferStatusesFrom(source));
        assertBalance(source, BigDecimal.valueOf(5000 - 100 * completed) + ".00");
        assertBalance(target, BigDecimal.valueOf(100 * completed) + ".00");
    }

    // ----- helpers -----

    /**
     * Checks the answers of {@code total} racers that each try to use part of a budget only {@code fit}
     * of them can have. Returns how many completed.
     * <ul>
     *   <li>Pessimistic: exactly {@code fit} complete, the rest get {@code refusal}.</li>
     *   <li>Optimistic: some may get ACCOUNT_BUSY instead. Never more than {@code fit} complete, and if
     *       anyone got {@code refusal}, the budget really was used up: exactly {@code fit} completed.</li>
     *   <li>Both: no other answer (no deadlock, no 500).</li>
     * </ul>
     */
    private long assertOutcomes(
            Map<String, Long> outcomes, int total, int fit, String refusal, Results<TransferResult> results) {
        long completed = outcomes.getOrDefault("201", 0L);
        long refused = outcomes.getOrDefault(refusal, 0L);
        long busy = optimistic() ? outcomes.getOrDefault(BUSY, 0L) : 0L;
        String why = "outcomes: " + outcomes + ", first error: " + firstUnexpected(results);
        assertEquals(total, completed + refused + busy, () -> "an unexpected answer, " + why);
        assertTrue(completed <= fit, () -> "more than " + fit + " got through, " + why);
        if (!optimistic()) {
            assertEquals(Map.of("201", (long) fit, refusal, (long) (total - fit)), Map.copyOf(outcomes), why);
        } else if (refused > 0) {
            assertEquals(fit, completed, () -> refusal + " before the budget was used up, " + why);
        }
        return completed;
    }

    /** The transfers table for {@code completed} COMPLETED and {@code failed} FAILED rows (none for ACCOUNT_BUSY). */
    private static Map<String, Long> rows(long completed, long failed) {
        Map<String, Long> rows = new java.util.HashMap<>();
        if (completed > 0) {
            rows.put("COMPLETED", completed);
        }
        if (failed > 0) {
            rows.put("FAILED", failed);
        }
        return rows;
    }

    protected static long newUserId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    protected static TransferRequest request(LedgerAccount from, LedgerAccount to, String amount) {
        return new TransferRequest(from.getId(), to.getAccountNumber(), new BigDecimal(amount), "Race test");
    }

    /** "201" for a completed transfer, the error code for a business failure, the class otherwise. */
    private static String describe(Outcome<TransferResult> outcome) {
        if (outcome.succeeded()) {
            return String.valueOf(outcome.value().httpStatus());
        }
        return outcome.error() instanceof BusinessException business
                ? business.getErrorCode().name()
                : outcome.error().getClass().getSimpleName();
    }

    private static Throwable firstUnexpected(Results<TransferResult> results) {
        return results.errors().stream()
                .filter(error -> !(error instanceof BusinessException))
                .findFirst()
                .orElse(null);
    }

    protected BigDecimal balanceOf(LedgerAccount account) {
        return jdbcTemplate.queryForObject(
                "SELECT balance FROM ledger_accounts WHERE id = ?", BigDecimal.class, account.getId());
    }

    protected BigDecimal totalBalance(List<LedgerAccount> accounts) {
        return accounts.stream().map(this::balanceOf).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * The cached {@code balance} column must equal what the postings say (credits minus debits
     * for a customer account). If a lost update had happened, the two would disagree.
     */
    protected void assertCachedBalancesMatchPostings(List<LedgerAccount> accounts) {
        for (LedgerAccount account : accounts) {
            BigDecimal fromPostings = jdbcTemplate.queryForObject(
                    """
                    SELECT COALESCE(SUM(CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END), 0)
                    FROM postings WHERE account_id = ?
                    """,
                    BigDecimal.class,
                    account.getId());
            assertEquals(0, fromPostings.compareTo(balanceOf(account)),
                    "account " + account.getId() + ": balance " + balanceOf(account)
                            + " but postings say " + fromPostings);
        }
    }

    private int transferJournalEntriesTouching(LedgerAccount account) {
        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(DISTINCT e.id) FROM journal_entries e JOIN postings p ON p.entry_id = e.id
                WHERE e.source = 'TRANSFER' AND p.account_id = ?
                """,
                Integer.class,
                account.getId());
    }

    private Map<String, Long> transferStatusesFrom(LedgerAccount account) {
        return jdbcTemplate.queryForList(
                        "SELECT status FROM transfers WHERE from_account_id = ?", String.class, account.getId())
                .stream()
                .collect(Collectors.groupingBy(status -> status, Collectors.counting()));
    }

    private int countTransfers(List<LedgerAccount> accounts, String status) {
        return accounts.stream()
                .mapToInt(account -> transferStatusesFrom(account).getOrDefault(status, 0L).intValue())
                .sum();
    }
}

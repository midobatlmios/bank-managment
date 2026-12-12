package com.bank.management.ledger.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.account.AccountFreezeService;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.metrics.LedgerMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tasks 6.7.2 and 6.7.3: transfers with {@code banking.transfer.locking=optimistic} (DESIGN §8.5
 * "Optimistic mode"). A try that loses a collision ends in Spring's {@code OptimisticLockingFailureException},
 * rolls back completely, and runs again (at most 5 tries); after 5 lost tries: 409 ACCOUNT_BUSY.
 *
 * <p>How a collision is forced: in optimistic mode PostingService calls {@code accountRepository.flush()}
 * to send the account UPDATEs, after every check (status, freezes, daily limit, overdraft). A spy runs
 * something else <b>on another thread</b> just before that flush and waits for it to commit. Another
 * thread, because on this one it would join our transaction. Our transfer then updates accounts that
 * changed since it read them, which its version check must catch. (Earlier, e.g. right after the read,
 * the checks would still see the change: a freeze there is simply ACCOUNT_FROZEN.)
 */
@TestPropertySource(properties = "banking.transfer.locking=optimistic")
class OptimisticTransferTest extends TransferTestSupport {
    @MockitoSpyBean
    private LedgerAccountRepository accountRepository;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private AccountFreezeService freezeService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager entityManager;

    /** What to run once, just before the next transfer updates its accounts. Null: nothing. */
    private final AtomicReference<Runnable> beforeNextUpdate = new AtomicReference<>();

    /** What to run before <b>every</b> update, so every try loses. Null: nothing. */
    private final AtomicReference<Runnable> beforeEveryUpdate = new AtomicReference<>();

    @BeforeEach
    void runSomethingJustBeforeTheUpdate() {
        doAnswer(invocation -> {
            Runnable competitor = beforeNextUpdate.getAndSet(null);
            if (competitor == null) {
                competitor = beforeEveryUpdate.get();
            }
            if (competitor != null) {
                CompletableFuture.runAsync(competitor).get(30, TimeUnit.SECONDS);
            }
            // The real flush. (A repository is an interface behind a proxy: Mockito can't call its
            // "real method".) Converted to Spring's exceptions as the repository itself does.
            try {
                entityManager.flush();
            } catch (RuntimeException exception) {
                RuntimeException translated = EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(exception);
                throw translated != null ? translated : exception;
            }
            return null;
        }).when(accountRepository).flush();
    }

    @AfterEach
    void forgetCompetitor() {
        beforeNextUpdate.set(null);
        beforeEveryUpdate.set(null);
    }

    @Test
    void aTransferWithoutCompetitionWorksAndTakesNoLock() throws Exception {
        deposit(alice, "500.00");
        long reads = timerCount("optimistic", "transfer");
        long postingLocks = timerCount("pessimistic", "posting");

        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isCreated());

        assertBalance(alice, "400.00");
        assertBalance(bob, "100.00");
        assertThat(timerCount("optimistic", "transfer")).isEqualTo(reads + 1);
        // PostingService got the accounts already read: no second lock query.
        assertThat(timerCount("pessimistic", "posting")).isEqualTo(postingLocks);
    }

    @Test
    void whenAnotherTransferChangesTheAccountFirstThisOneTriesAgainAndSucceeds() throws Exception {
        deposit(alice, "500.00");
        double retried = collisions(LedgerMetrics.COLLISION_RETRIED);
        beforeNextUpdate.set(() -> perform(() ->
                transfer(aliceId, key(), alice, bob, "70.00").andExpect(status().isCreated())));

        String reference = transfer(aliceId, key(), alice, bob, "100.00")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        // The first try lost and rolled back; the second, a new transaction, saw the 70 and went through.
        assertBalance(alice, "330.00");
        assertBalance(bob, "170.00");
        assertThat(transfersFrom(alice)).isEqualTo(2);
        assertThat(journalEntries(objectMapper.readTree(reference).get("reference").asString())).isEqualTo(1);
        assertThat(collisions(LedgerMetrics.COLLISION_RETRIED)).isEqualTo(retried + 1);
    }

    @Test
    void aFreezePlacedAfterTheChecksStopsTheDebit() throws Exception {
        deposit(alice, "500.00");
        // fraud-service's freeze commits after our last check ("no freeze") and before our update.
        beforeNextUpdate.set(() -> transactionTemplate.executeWithoutResult(status ->
                freezeService.addFraudFreezeIfMissing(alice.getId(), 42L, Instant.now())));

        // Without the version bump on freezes the first try would have debited the frozen account.
        // With it, the first try loses; the second one sees the freeze: FAILED, ACCOUNT_FROZEN.
        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isUnprocessableContent());

        assertBalance(alice, "500.00");
        assertBalance(bob, "0.00");
        assertThat(latestTransferFrom(alice)).containsEntry("failure_code", "ACCOUNT_FROZEN");
    }

    @Test
    void whenEveryTryLosesTheAnswerIsAccountBusyAndNothingIsKept() throws Exception {
        deposit(alice, "500.00");
        double retried = collisions(LedgerMetrics.COLLISION_RETRIED);
        double gaveUp = collisions(LedgerMetrics.COLLISION_GAVE_UP);
        // Something else changes Alice's account before each of our updates: a 1.00 deposit (it locks;
        // it isn't an optimistic transfer, so it doesn't come back through this hook).
        beforeEveryUpdate.set(() -> deposit(alice, "1.00"));
        String key = key();

        MvcResult busy = transfer(aliceId, key, alice, bob, "100.00")
                .andExpect(status().isConflict())
                .andReturn();

        assertThat(busy.getResponse().getContentAsString()).contains("ACCOUNT_BUSY");
        assertThat(collisions(LedgerMetrics.COLLISION_RETRIED)).isEqualTo(retried + 4);
        assertThat(collisions(LedgerMetrics.COLLISION_GAVE_UP)).isEqualTo(gaveUp + 1);
        // 5 tries, 5 deposits; none of our debits stayed, no transfer row, no idempotency answer.
        assertBalance(alice, "505.00");
        assertBalance(bob, "0.00");
        assertThat(transfersFrom(alice)).isZero();
        assertThat(idempotencyRecords(aliceId)).isZero();

        // The account is quiet again: the same key works.
        beforeEveryUpdate.set(null);
        transfer(aliceId, key, alice, bob, "100.00").andExpect(status().isCreated());
        assertBalance(alice, "405.00");
    }

    @Test
    void placingAndReleasingAFreezeRaisesTheAccountVersion() {
        long before = version(alice);

        transactionTemplate.executeWithoutResult(status ->
                freezeService.addFraudFreezeIfMissing(alice.getId(), 43L, Instant.now()));
        long afterFreeze = version(alice);
        transactionTemplate.executeWithoutResult(status ->
                freezeService.releaseFraudFreeze(alice.getId(), 43L, Instant.now()));

        assertThat(afterFreeze).isEqualTo(before + 1);
        assertThat(version(alice)).isEqualTo(before + 2);
    }

    private long version(com.bank.management.ledger.account.LedgerAccount account) {
        return jdbcTemplate.queryForObject(
                "SELECT version FROM ledger_accounts WHERE id = ?", Long.class, account.getId());
    }

    private double collisions(String result) {
        Counter counter = registry.find("transfer.collisions").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    private long timerCount(String mode, String where) {
        Timer timer = registry.find("lock.wait").tag("where", where).tag("mode", mode).timer();
        return timer == null ? 0 : timer.count();
    }

    /** MockMvc calls throw checked exceptions; a Runnable can't. */
    private static void perform(ThrowingAction action) {
        try {
            action.run();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        } catch (AssertionError error) {
            throw error;
        }
    }

    private interface ThrowingAction {
        void run() throws Exception;
    }
}

package com.bank.management.ledger.jobs;

import com.bank.management.ledger.reconciliation.ReconciliationRunResponse;
import com.bank.management.ledger.reconciliation.ReconciliationService;
import com.bank.management.ledger.reconciliation.ReconciliationStatus;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * When each job runs (DESIGN §8.6), each under its own ShedLock (§5.6).
 *
 * <p>The work lives in the job classes; this class only says "when" and "only one at a time".
 * Tests call the job classes directly with a pinned clock, and call these methods to prove
 * the lock. Methods return nothing: when ShedLock skips a run, there is no result to return.
 *
 * <p>{@code lockAtMostFor}: if the instance running a job dies, the lock frees itself after
 * this time. It must be longer than a normal run. {@code lockAtLeastFor}: keeps the lock a
 * little after a very fast run, so a second instance whose clock is a few seconds behind
 * doesn't start the same run again right away.
 *
 * <p>Cron times are in the business time zone (Africa/Casablanca), like the bank's day.
 */
@Component
public class ScheduledJobs {
    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);

    private final HoldExpiryJob holdExpiryJob;
    private final FraudRecheckJob fraudRecheckJob;
    private final CashApprovalExpiryJob cashApprovalExpiryJob;
    private final CleanupJob cleanupJob;
    private final DailyBalanceSnapshotJob dailyBalanceSnapshotJob;
    private final MonthlyFeeJob monthlyFeeJob;
    private final MonthlyInterestJob monthlyInterestJob;
    private final ReconciliationService reconciliationService;

    public ScheduledJobs(
            HoldExpiryJob holdExpiryJob,
            FraudRecheckJob fraudRecheckJob,
            CashApprovalExpiryJob cashApprovalExpiryJob,
            CleanupJob cleanupJob,
            DailyBalanceSnapshotJob dailyBalanceSnapshotJob,
            MonthlyFeeJob monthlyFeeJob,
            MonthlyInterestJob monthlyInterestJob,
            ReconciliationService reconciliationService) {
        this.holdExpiryJob = holdExpiryJob;
        this.fraudRecheckJob = fraudRecheckJob;
        this.cashApprovalExpiryJob = cashApprovalExpiryJob;
        this.cleanupJob = cleanupJob;
        this.dailyBalanceSnapshotJob = dailyBalanceSnapshotJob;
        this.monthlyFeeJob = monthlyFeeJob;
        this.monthlyInterestJob = monthlyInterestJob;
        this.reconciliationService = reconciliationService;
    }

    @Scheduled(cron = "0 */5 * * * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "holdExpiry", lockAtMostFor = "PT4M", lockAtLeastFor = "PT30S")
    public void expireHolds() {
        int expired = holdExpiryJob.run();
        if (expired > 0) {
            log.info("Hold expiry: {} transfer(s) expired", expired);
        }
    }

    /**
     * Every minute at second 15, away from the hold expiry (:00) and the cash approval expiry (:30).
     * {@code lockAtMostFor} 50 s: a run is at most 50 answers under 1 s each, and stops at the first
     * "unavailable". If a run ever overran it, a second one would still change nothing twice: each
     * hold is locked and checked again before it changes.
     */
    @Scheduled(cron = "15 * * * * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "fraudRecheck", lockAtMostFor = "PT50S", lockAtLeastFor = "PT10S")
    public void recheckFraud() {
        FraudRecheckJob.Result result = fraudRecheckJob.run();
        if (result.total() > 0) {
            log.info("Fraud recheck: {}", result.outcomes());
        }
        if (result.fraudStillDown()) {
            log.warn("Fraud recheck: fraud-service still unavailable; holds wait for the next run");
        }
    }

    /** 30 s after the hold expiry, so the two jobs don't start at the same second. */
    @Scheduled(cron = "30 */5 * * * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "cashApprovalExpiry", lockAtMostFor = "PT4M", lockAtLeastFor = "PT30S")
    public void expireCashApprovals() {
        int expired = cashApprovalExpiryJob.run();
        if (expired > 0) {
            log.info("Cash approval expiry: {} operation(s) expired", expired);
        }
    }

    /** 00:05, not 00:00: a posting stamped 23:59:59.999 may still be committing at midnight. */
    @Scheduled(cron = "0 5 0 * * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "dailyBalanceSnapshot", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void snapshotDailyBalances() {
        int written = dailyBalanceSnapshotJob.run();
        log.info("Daily balance snapshot: {} row(s) written", written);
    }

    /** 1st of the month, 02:00: the fee for the month that just ended. */
    @Scheduled(cron = "0 0 2 1 * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "monthlyFee", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void chargeMonthlyFees() {
        MonthlyFeeJob.Result result = monthlyFeeJob.run();
        log.info("Monthly fee: {} charged, {} waived", result.charged(), result.waived());
    }

    /** 1st of the month, 02:30: interest for the month that just ended. */
    @Scheduled(cron = "0 30 2 1 * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "monthlyInterest", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void payMonthlyInterest() {
        int paid = monthlyInterestJob.run();
        log.info("Monthly interest: paid to {} account(s)", paid);
    }

    /**
     * Every day at 03:00 (DESIGN §8.7): after the night's snapshot (00:05) and, on the 1st, after
     * the fee (02:00) and interest (02:30) postings, so it checks the books once they are done.
     * A MISMATCH is stored and raises reconciliation.failed (the service does that); here we only
     * log the outcome. The service records ERROR itself if the checks crash.
     */
    @Scheduled(cron = "0 0 3 * * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "dailyReconciliation", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void reconcileDaily() {
        ReconciliationRunResponse run = reconciliationService.run();
        if (run.status() == ReconciliationStatus.OK) {
            log.info("Daily reconciliation {}: OK", run.id());
        } else {
            log.error("Daily reconciliation {}: {}", run.id(), run.status());
        }
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "${banking.business-time-zone}")
    @SchedulerLock(name = "cleanup", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void cleanup() {
        CleanupJob.Result result = cleanupJob.run();
        log.info("Cleanup: {} idempotency record(s), {} sent outbox event(s) deleted",
                result.idempotencyRecordsDeleted(), result.outboxEventsDeleted());
    }
}

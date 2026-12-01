package com.bank.management.ledger.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.cash.CashOperationRequest;
import com.bank.management.ledger.cash.CashOperationService;
import com.bank.management.ledger.fraud.FraudDecision;
import com.bank.management.ledger.fraud.TestFraudClient;
import com.bank.management.ledger.test.TestAccounts;
import com.bank.management.ledger.test.TestClock;
import com.bank.management.ledger.transfer.TransferRequest;
import com.bank.management.ledger.transfer.TransferResult;
import com.bank.management.ledger.transfer.TransferService;
import com.bank.management.ledger.transfer.TransferTransactionService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 2.9: the three simple jobs (DESIGN §8.6) with a pinned {@link TestClock}, and ShedLock.
 *
 * <p>"Done when": each job is proven with a fixed clock, and running it twice changes nothing
 * more. Other tests in this class may leave rows the jobs also touch (the order is random), so
 * every test checks <i>its own</i> rows, and "twice changes nothing" is checked as "the second
 * run does nothing at all".
 */
@SpringBootTest
@ActiveProfiles("test")
class ScheduledJobsTest {
    private static final Instant T0 = Instant.parse("2030-01-15T09:00:00Z");
    private static final long EMPLOYEE_ID = 201;
    private static final long OTHER_EMPLOYEE_ID = 202;

    @Autowired
    private TestClock clock;

    @Autowired
    private HoldExpiryJob holdExpiryJob;

    @Autowired
    private CashApprovalExpiryJob cashApprovalExpiryJob;

    @Autowired
    private CleanupJob cleanupJob;

    @Autowired
    private ScheduledJobs scheduledJobs;

    @Autowired
    private TransferService transferService;

    @Autowired
    private TransferTransactionService transferTransactionService;

    @Autowired
    private CashOperationService cashOperationService;

    @Autowired
    private TestFraudClient fraudClient;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void pinTheClock() {
        clock.pinAt(T0);
    }

    @AfterEach
    void cleanUp() {
        fraudClient.reset();
        SecurityContextHolder.clearContext();
        // Free every lock for the next test (expire, don't delete: see the ShedLock test).
        jdbcTemplate.update("UPDATE shedlock SET lock_until = UTC_TIMESTAMP(3) - INTERVAL 1 SECOND");
    }

    // ----- hold expiry -----

    @Test
    void holdExpiresExactlyAfter48HoursAndOnlyOnce() {
        long holdId = aHeldTransfer();
        assertEquals("ON_HOLD", transferStatus(holdId));

        clock.advance(Duration.ofHours(48).minusMillis(1));
        holdExpiryJob.run();
        assertEquals("ON_HOLD", transferStatus(holdId), "1 ms before the end, the hold stays");

        clock.advance(Duration.ofMillis(1));
        holdExpiryJob.run();
        assertEquals("EXPIRED", transferStatus(holdId));
        assertEquals("EXPIRED", jdbcTemplate.queryForObject(
                "SELECT failure_code FROM transfers WHERE id = ?", String.class, holdId));
        assertEquals(1, failedEvents(holdId), "one transfer.failed event (code EXPIRED, DESIGN §8.8)");
        String eventCode = jdbcTemplate.queryForObject(
                """
                SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.payload.code')) FROM outbox_events
                WHERE event_type = 'transfer.failed' AND aggregate_type = 'transfer' AND aggregate_id = ?
                """,
                String.class, String.valueOf(holdId));
        assertEquals("EXPIRED", eventCode);

        // Twice changes nothing more.
        clock.advance(Duration.ofMinutes(5));
        assertEquals(0, holdExpiryJob.run());
        assertEquals("EXPIRED", transferStatus(holdId));
        assertEquals(1, failedEvents(holdId));
    }

    @Test
    void aHoldCancelledByTheCustomerIsLeftAlone() {
        long ownerId = newUserId();
        long holdId = aHeldTransfer(ownerId);
        transferTransactionService.cancel(holdId, ownerId);

        clock.advance(Duration.ofHours(49));
        holdExpiryJob.run();

        assertEquals("CANCELLED", transferStatus(holdId));
        assertEquals(1, failedEvents(holdId), "only the cancel's event, none from the job");
    }

    // ----- cash approval expiry -----

    @Test
    void pendingCashOperationExpiresAfter24HoursAndOnlyOnce() {
        long operationId = aPendingCashDeposit();

        clock.advance(Duration.ofHours(24).minusMillis(1));
        cashApprovalExpiryJob.run();
        assertEquals("PENDING_APPROVAL", cashStatus(operationId));

        clock.advance(Duration.ofMillis(1));
        cashApprovalExpiryJob.run();
        assertEquals("EXPIRED", cashStatus(operationId));

        clock.advance(Duration.ofMinutes(5));
        assertEquals(0, cashApprovalExpiryJob.run(), "twice changes nothing more");
        assertEquals("EXPIRED", cashStatus(operationId));
    }

    /** The 24 h rule doesn't wait for the job: an approval after 24 h is refused anyway. */
    @Test
    void approvingAfter24HoursIsRefusedEvenBeforeTheJobRuns() {
        long operationId = aPendingCashDeposit();
        clock.advance(Duration.ofHours(24));

        signInAsEmployee(OTHER_EMPLOYEE_ID);
        BusinessException refused = assertThrows(BusinessException.class,
                () -> cashOperationService.approve(operationId, "approve-" + UUID.randomUUID()));

        assertEquals(ErrorCode.INVALID_STATE, refused.getErrorCode());
        assertEquals("PENDING_APPROVAL", cashStatus(operationId), "no money moved, the job will expire it");
    }

    @Test
    void approvedOperationIsNotExpired() {
        long operationId = aPendingCashDeposit();
        clock.advance(Duration.ofHours(23));
        signInAsEmployee(OTHER_EMPLOYEE_ID);
        cashOperationService.approve(operationId, "approve-" + UUID.randomUUID());

        clock.advance(Duration.ofHours(2));
        cashApprovalExpiryJob.run();

        assertEquals("COMPLETED", cashStatus(operationId));
    }

    // ----- cleanup -----

    @Test
    void cleanupDeletesOnlyWhatIsOldEnoughAndOnlyOnce() {
        String expiredKey = idempotencyRecord(T0.minusSeconds(1));
        String liveKey = idempotencyRecord(T0.plusSeconds(60));
        String oldSent = outboxEvent("SENT", T0.minus(Duration.ofDays(8)));
        String recentSent = outboxEvent("SENT", T0.minus(Duration.ofDays(6)));
        String oldPending = outboxEvent("PENDING", null);
        String oldFailed = outboxEvent("FAILED", null);

        cleanupJob.run();

        assertEquals(List.of(liveKey), existingKeys(List.of(expiredKey, liveKey)));
        assertEquals(List.of(recentSent, oldPending, oldFailed),
                existingEvents(List.of(oldSent, recentSent, oldPending, oldFailed)),
                "PENDING and FAILED rows are never deleted; SENT only after 7 days");

        assertEquals(new CleanupJob.Result(0, 0), cleanupJob.run(), "twice changes nothing more");
    }

    /** More rows than one batch: the loop must keep going until a batch comes back short. */
    @Test
    void cleanupWorksThroughSeveralBatches() {
        int count = CleanupJob.BATCH_SIZE * 2 + 500;
        // Our own scope: other tests of this class leave records too (random order).
        String scope = "cleanup:" + UUID.randomUUID();
        // One INSERT ... SELECT over the numbers 0..9999 (four digit tables crossed), keeping
        // the first `count`: much faster than 2,500 single inserts.
        jdbcTemplate.update(
                """
                INSERT INTO idempotency_records
                    (scope, idem_key, request_hash, response_status, response_body, created_at, expires_at)
                SELECT ?, CONCAT('batch-', n), REPEAT('a', 64), 201, '{}', ?, ?
                FROM (SELECT a.d + 10 * b.d + 100 * c.d + 1000 * e.d AS n
                      FROM (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                            UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8
                            UNION ALL SELECT 9) a
                      CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                            UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8
                            UNION ALL SELECT 9) b
                      CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                            UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8
                            UNION ALL SELECT 9) c
                      CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                            UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8
                            UNION ALL SELECT 9) e) numbers
                WHERE n < ?
                """,
                scope, Timestamp.from(T0.minus(Duration.ofDays(8))), Timestamp.from(T0.minusSeconds(1)), count);
        assertEquals(count, recordsIn(scope));

        CleanupJob.Result result = cleanupJob.run();

        assertEquals(0, recordsIn(scope));
        assertTrue(result.idempotencyRecordsDeleted() >= count, "at least our " + count + " rows");
    }

    private int recordsIn(String scope) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_records WHERE scope = ?", Integer.class, scope);
    }

    // ----- ShedLock -----

    /**
     * Another instance holds the lock: our run is skipped. Once the lock is gone, it runs.
     * The lock is written with MySQL's clock (UTC_TIMESTAMP), like ShedLock's own rows.
     */
    @Test
    void aJobLockedByAnotherInstanceDoesNotRun() {
        long holdId = aHeldTransfer();
        clock.advance(Duration.ofHours(48));
        jdbcTemplate.update(
                """
                INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
                VALUES ('holdExpiry', UTC_TIMESTAMP(3) + INTERVAL 10 MINUTE, UTC_TIMESTAMP(3), 'other-instance')
                """);

        scheduledJobs.expireHolds();
        assertEquals("ON_HOLD", transferStatus(holdId), "skipped: another instance has the lock");

        // The other instance's lock runs out. (Deleting the row would not work: ShedLock
        // remembers the rows it has seen and then only UPDATEs a lock whose time is over.)
        jdbcTemplate.update(
                "UPDATE shedlock SET lock_until = UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE name = 'holdExpiry'");
        scheduledJobs.expireHolds();
        assertEquals("EXPIRED", transferStatus(holdId));
        assertNotEquals("other-instance", lockOwner(), "the lock row is now ours");
    }

    // ----- daily reconciliation -----

    /** The 03:00 job stores a run like the admin endpoint does; on a healthy ledger it says OK. */
    @Test
    void dailyReconciliationStoresAnOkRun() {
        testAccounts.aCustomerAccount().ownedBy(newUserId()).withBalance("75.00").create();
        long before = latestRunId();

        scheduledJobs.reconcileDaily();

        long runId = latestRunId();
        assertTrue(runId > before, "a new reconciliation_runs row");
        assertEquals("OK", jdbcTemplate.queryForObject(
                "SELECT status FROM reconciliation_runs WHERE id = ?", String.class, runId));
    }

    @Test
    void dailyReconciliationLockedByAnotherInstanceDoesNotRun() {
        jdbcTemplate.update(
                """
                INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
                VALUES ('dailyReconciliation', UTC_TIMESTAMP(3) + INTERVAL 10 MINUTE, UTC_TIMESTAMP(3), 'other-instance')
                ON DUPLICATE KEY UPDATE lock_until = VALUES(lock_until), locked_by = VALUES(locked_by)
                """);
        long before = latestRunId();

        scheduledJobs.reconcileDaily();

        assertEquals(before, latestRunId(), "skipped: another instance is reconciling");
    }

    private long latestRunId() {
        return jdbcTemplate.queryForObject("SELECT COALESCE(MAX(id), 0) FROM reconciliation_runs", Long.class);
    }

    // ----- helpers -----

    private long aHeldTransfer() {
        return aHeldTransfer(newUserId());
    }

    /** A REVIEW from the fraud service puts the transfer ON_HOLD for 48 h (no money moves). */
    private long aHeldTransfer(long ownerId) {
        LedgerAccount from = testAccounts.aCustomerAccount().ownedBy(ownerId).withBalance("500.00").create();
        LedgerAccount to = testAccounts.aCustomerAccount().ownedBy(ownerId + 1).create();
        fraudClient.setDecision(FraudDecision.REVIEW);
        TransferResult result = transferService.create(ownerId, "hold-" + UUID.randomUUID(),
                new TransferRequest(from.getId(), to.getAccountNumber(), new BigDecimal("100.00"), "held"));
        fraudClient.reset();
        assertEquals(202, result.httpStatus());
        return result.body().id();
    }

    /** 50,000 or more needs a second employee (four-eyes rule), so it waits as PENDING_APPROVAL. */
    private long aPendingCashDeposit() {
        LedgerAccount account = testAccounts.aCustomerAccount().ownedBy(newUserId()).create();
        signInAsEmployee(EMPLOYEE_ID);
        long id = cashOperationService.deposit("cash-" + UUID.randomUUID(),
                new CashOperationRequest(account.getId(), new BigDecimal("60000.00"))).body().id();
        SecurityContextHolder.clearContext();
        assertEquals("PENDING_APPROVAL", cashStatus(id));
        return id;
    }

    private String idempotencyRecord(Instant expiresAt) {
        String key = "cleanup-" + UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO idempotency_records
                    (scope, idem_key, request_hash, response_status, response_body, created_at, expires_at)
                VALUES ('cleanup:single', ?, REPEAT('a', 64), 201, '{}', ?, ?)
                """,
                key, Timestamp.from(expiresAt.minus(Duration.ofDays(7))), Timestamp.from(expiresAt));
        return key;
    }

    private String outboxEvent(String status, Instant sentAt) {
        String eventId = UUID.randomUUID().toString();
        Timestamp longAgo = Timestamp.from(T0.minus(Duration.ofDays(30)));
        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (event_id, aggregate_type, aggregate_id, aggregate_version, event_type,
                    routing_key, payload, status, attempts, next_attempt_at, created_at, sent_at)
                VALUES (?, 'test', '1', 1, 'test.event', 'test.event', '{}', ?, 0, ?, ?, ?)
                """,
                eventId, status, longAgo, longAgo, sentAt == null ? null : Timestamp.from(sentAt));
        return eventId;
    }

    private List<String> existingKeys(List<String> keys) {
        return keys.stream()
                .filter(key -> jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM idempotency_records WHERE idem_key = ?", Integer.class, key) > 0)
                .toList();
    }

    private List<String> existingEvents(List<String> eventIds) {
        return eventIds.stream()
                .filter(id -> jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM outbox_events WHERE event_id = ?", Integer.class, id) > 0)
                .toList();
    }

    private String transferStatus(long id) {
        return jdbcTemplate.queryForObject("SELECT status FROM transfers WHERE id = ?", String.class, id);
    }

    private String cashStatus(long id) {
        return jdbcTemplate.queryForObject("SELECT status FROM cash_operations WHERE id = ?", String.class, id);
    }

    private int failedEvents(long transferId) {
        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) FROM outbox_events
                WHERE event_type = 'transfer.failed' AND aggregate_type = 'transfer' AND aggregate_id = ?
                """,
                Integer.class, String.valueOf(transferId));
    }

    private String lockOwner() {
        return jdbcTemplate.queryForObject("SELECT locked_by FROM shedlock WHERE name = 'holdExpiry'", String.class);
    }

    private static long newUserId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    private static void signInAsEmployee(long employeeId) {
        CurrentUser employee = new CurrentUser(employeeId, Set.of("EMPLOYEE"));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                employee, null, Set.of(new SimpleGrantedAuthority("ROLE_EMPLOYEE"))));
    }
}

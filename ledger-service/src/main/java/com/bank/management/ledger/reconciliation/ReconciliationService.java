package com.bank.management.ledger.reconciliation;

import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.common.web.page.PageResponse;
import java.time.Clock;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs the reconciliation (DESIGN §8.7) and keeps a {@code reconciliation_runs} row per run.
 *
 * <p>A run is three short transactions, not one long one:
 * <ol>
 *   <li>Insert the row as RUNNING and commit, so even a run that dies halfway leaves a trace.
 *   <li>Run the checks ({@link ReconciliationChecks}, read-only, one snapshot).
 *   <li>Save OK or MISMATCH, and on MISMATCH the {@code reconciliation.failed} outbox event,
 *       in the same transaction: the stored result and the alert can never disagree (§5.4).
 * </ol>
 * If step 2 throws, the row becomes ERROR (with the error) and the exception goes on up.
 *
 * <p><b>Two ways in</b> (task 6.11). {@link #run()} does all three steps on the caller's thread: the
 * daily job. {@link #start()} does step 1, then steps 2 and 3 on a background thread, and returns the
 * RUNNING row at once: the admin endpoint, because a run now takes longer than the gateway's 10 s
 * timeout. One background run at a time: {@link #start()} during a run returns that run.
 *
 * <p>{@link TransactionTemplate} is used for steps 1 and 3 instead of {@code @Transactional},
 * because they are methods of this same class: {@code @Transactional} works through a Spring
 * proxy, and a call from inside the class doesn't go through the proxy.
 */
@Service
public class ReconciliationService {
    private static final String EVENT_TYPE = "reconciliation.failed";
    private static final Logger LOGGER = LoggerFactory.getLogger(ReconciliationService.class);
    private static final long NONE = 0;

    /** One thread: a second full scan at the same time would only slow both down. */
    private final ExecutorService background = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "reconciliation");
        thread.setDaemon(true);
        return thread;
    });
    /** The id of the background run going on now, or {@link #NONE}. */
    private final AtomicLong backgroundRunId = new AtomicLong(NONE);

    private final ReconciliationChecks checks;
    private final JdbcTemplate jdbcTemplate;
    private final OutboxService outboxService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ReconciliationService(
            ReconciliationChecks checks,
            JdbcTemplate jdbcTemplate,
            OutboxService outboxService,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper,
            Clock clock) {
        this.clock = clock;
        this.checks = checks;
        this.jdbcTemplate = jdbcTemplate;
        this.outboxService = outboxService;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    /** All three steps on this thread; a failed check is thrown after the row says ERROR. The daily job. */
    public ReconciliationRunResponse run() {
        long runId = Objects.requireNonNull(transactionTemplate.execute(status -> insertRunning(Instant.now(clock))));
        complete(runId);
        return findById(runId);
    }

    /**
     * Step 1 now, steps 2 and 3 in the background; returns the RUNNING row (the endpoint answers 202).
     * If a background run is already going, returns that one instead of starting another.
     * {@code synchronized}: two admins clicking at once must not both see "nothing running".
     */
    public synchronized ReconciliationRunResponse start() {
        long running = backgroundRunId.get();
        if (running != NONE) {
            return findById(running);
        }
        long runId = Objects.requireNonNull(transactionTemplate.execute(status -> insertRunning(Instant.now(clock))));
        backgroundRunId.set(runId);
        try {
            background.execute(() -> {
                try {
                    complete(runId);
                } catch (RuntimeException failure) {
                    // Already saved as ERROR by complete(); nobody waits for the exception here.
                    LOGGER.error("Reconciliation run {} ended in ERROR", runId, failure);
                } finally {
                    backgroundRunId.compareAndSet(runId, NONE);
                }
            });
        } catch (RuntimeException rejected) {
            // The executor is shutting down: don't leave a RUNNING row that nothing will finish.
            backgroundRunId.compareAndSet(runId, NONE);
            transactionTemplate.executeWithoutResult(status -> finish(runId, ReconciliationStatus.ERROR,
                    Map.of("error", "Not started: " + rejected.getClass().getSimpleName())));
            throw rejected;
        }
        return findById(runId);
    }

    @PreDestroy
    void stopBackground() {
        background.shutdownNow();
    }

    /** Steps 2 and 3 for a RUNNING row. */
    private void complete(long runId) {
        ReconciliationReport report;
        try {
            report = checks.check();
        } catch (RuntimeException failure) {
            transactionTemplate.executeWithoutResult(status -> finish(runId, ReconciliationStatus.ERROR,
                    Map.of("error", failure.getClass().getSimpleName() + ": " + failure.getMessage())));
            throw failure;
        }

        transactionTemplate.executeWithoutResult(status -> {
            if (report.ok()) {
                finish(runId, ReconciliationStatus.OK, report);
            } else {
                finish(runId, ReconciliationStatus.MISMATCH, report);
                outboxService.add(new EventEnvelope<>(
                        UUID.randomUUID(),
                        EVENT_TYPE,
                        1,
                        Instant.now(clock),
                        "ledger-service",
                        "reconciliation_run:" + runId,
                        1,
                        new ReconciliationFailedEvent(runId, report.mismatchCount())));
            }
        });
    }

    public ReconciliationRunResponse findById(long runId) {
        return jdbcTemplate.query(
                        "SELECT id, started_at, finished_at, status, details FROM reconciliation_runs WHERE id = ?",
                        this::mapRun,
                        runId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Reconciliation run not found"));
    }

    /** Newest first. */
    public PageResponse<ReconciliationRunResponse> findRuns(int page, int size) {
        long total = Objects.requireNonNull(
                jdbcTemplate.queryForObject("SELECT COUNT(*) FROM reconciliation_runs", Long.class));
        List<ReconciliationRunResponse> content = jdbcTemplate.query(
                """
                SELECT id, started_at, finished_at, status, details FROM reconciliation_runs
                ORDER BY id DESC
                LIMIT ? OFFSET ?
                """,
                this::mapRun,
                size,
                (long) page * size);
        return new PageResponse<>(content, page, size, total, (int) ((total + size - 1) / size));
    }

    private long insertRunning(Instant startedAt) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO reconciliation_runs (started_at, status) VALUES (?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            statement.setTimestamp(1, Timestamp.from(startedAt));
            statement.setString(2, ReconciliationStatus.RUNNING.name());
            return statement;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    private void finish(long runId, ReconciliationStatus status, Object details) {
        jdbcTemplate.update(
                "UPDATE reconciliation_runs SET finished_at = ?, status = ?, details = ? WHERE id = ?",
                Timestamp.from(Instant.now(clock)),
                status.name(),
                objectMapper.writeValueAsString(details),
                runId);
    }

    private ReconciliationRunResponse mapRun(ResultSet row, int rowNumber) throws SQLException {
        Timestamp finishedAt = row.getTimestamp("finished_at");
        String details = row.getString("details");
        return new ReconciliationRunResponse(
                row.getLong("id"),
                row.getTimestamp("started_at").toInstant(),
                finishedAt == null ? null : finishedAt.toInstant(),
                ReconciliationStatus.valueOf(row.getString("status")),
                details == null ? null : objectMapper.readTree(details));
    }
}

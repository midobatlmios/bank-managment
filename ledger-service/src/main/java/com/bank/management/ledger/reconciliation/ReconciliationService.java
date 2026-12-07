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
 * <p>{@link TransactionTemplate} is used for steps 1 and 3 instead of {@code @Transactional},
 * because they are methods of this same class: {@code @Transactional} works through a Spring
 * proxy, and a call from inside the class doesn't go through the proxy.
 */
@Service
public class ReconciliationService {
    private static final String EVENT_TYPE = "reconciliation.failed";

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

    public ReconciliationRunResponse run() {
        long runId = Objects.requireNonNull(transactionTemplate.execute(status -> insertRunning(Instant.now(clock))));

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
        return findById(runId);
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

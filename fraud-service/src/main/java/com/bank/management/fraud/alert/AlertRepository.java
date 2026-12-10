package com.bank.management.fraud.alert;

import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads and changes {@code fraud_alerts} (DESIGN §9).
 *
 * <p><b>Why {@code FOR UPDATE} before every change:</b> an employee resolving and the customer
 * answering can hit the same alert at the same moment. {@link #lock} makes the second one wait until
 * the first commits, then it reads the new state and its own checks refuse what no longer makes sense
 * (409). Without the lock both would read "OPEN" and the last write would silently win.
 *
 * <p>Every change also adds 1 to {@code version}, which events carry as {@code aggregateVersion}
 * (§5.5), so a consumer can tell the newer of two events about the same alert.
 */
@Repository
public class AlertRepository {
    private static final TypeReference<List<String>> CODES = new TypeReference<>() {
    };
    private static final String COLUMNS = """
            id, reference, user_id, account_id, transfer_reference, triggered_rules, risk_score, severity,
            decision, status, customer_response, assigned_to, resolution_notes, resolved_at, resolved_by,
            version, created_at, updated_at""";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<FraudAlert> rowMapper = this::map;

    public AlertRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public Optional<FraudAlert> find(long id) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM fraud_alerts WHERE id = ?", rowMapper, id)
                .stream().findFirst();
    }

    /** Reads the alert and locks it until the transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<FraudAlert> lock(long id) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM fraud_alerts WHERE id = ? FOR UPDATE", rowMapper, id)
                .stream().findFirst();
    }

    /**
     * Staff list, newest first. Index {@code idx_fraud_alerts_status} serves the filter by status.
     *
     * @param status   {@code null} for all
     * @param severity {@code null} for all
     */
    public Page<FraudAlert> search(AlertStatus status, Severity severity, PageRequest page) {
        List<Object> arguments = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (status != null) {
            where.append(" AND status = ?");
            arguments.add(status.name());
        }
        if (severity != null) {
            where.append(" AND severity = ?");
            arguments.add(severity.name());
        }
        return page(where.toString(), arguments, page);
    }

    /** A customer's own alerts, newest first. Index {@code idx_fraud_alerts_user}. */
    public Page<FraudAlert> forUser(long userId, PageRequest page) {
        List<Object> arguments = new ArrayList<>(List.of(userId));
        return page(" WHERE user_id = ?", arguments, page);
    }

    private Page<FraudAlert> page(String where, List<Object> arguments, PageRequest page) {
        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fraud_alerts" + where, Long.class, arguments.toArray());
        List<Object> pageArguments = new ArrayList<>(arguments);
        pageArguments.add(page.getPageSize());
        pageArguments.add(page.getOffset());
        List<FraudAlert> content = jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM fraud_alerts" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                rowMapper, pageArguments.toArray());
        return new PageImpl<>(content, page, total == null ? 0 : total);
    }

    /** OPEN → INVESTIGATING (or a new assignee on an alert already being investigated). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assign(long id, long assigneeId, Instant now) {
        update("UPDATE fraud_alerts SET assigned_to = ?, status = 'INVESTIGATING', version = version + 1,"
                + " updated_at = ? WHERE id = ?", assigneeId, Timestamp.from(now), id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(long id, AlertStatus outcome, String notes, long resolvedBy, Instant now) {
        update("UPDATE fraud_alerts SET status = ?, resolution_notes = ?, resolved_at = ?, resolved_by = ?,"
                + " version = version + 1, updated_at = ? WHERE id = ?",
                outcome.name(), notes, Timestamp.from(now), resolvedBy, Timestamp.from(now), id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordCustomerResponse(long id, CustomerResponse response, Severity severity, Instant now) {
        update("UPDATE fraud_alerts SET customer_response = ?, severity = ?, version = version + 1,"
                + " updated_at = ? WHERE id = ?", response.name(), severity.name(), Timestamp.from(now), id);
    }

    private void update(String sql, Object... arguments) {
        int rows = jdbcTemplate.update(sql, arguments);
        if (rows != 1) {
            // The row is locked by the caller, so it can't have disappeared: a bug, not a user error.
            throw new IllegalStateException("Expected to change 1 alert, changed " + rows);
        }
    }

    private FraudAlert map(ResultSet row, int number) throws SQLException {
        String customerResponse = row.getString("customer_response");
        long assignedTo = row.getLong("assigned_to");
        boolean unassigned = row.wasNull();
        long resolvedBy = row.getLong("resolved_by");
        boolean unresolved = row.wasNull();
        return new FraudAlert(
                row.getLong("id"),
                row.getString("reference"),
                row.getLong("user_id"),
                row.getLong("account_id"),
                row.getString("transfer_reference"),
                objectMapper.readValue(row.getString("triggered_rules"), CODES),
                row.getInt("risk_score"),
                Severity.valueOf(row.getString("severity")),
                Decision.valueOf(row.getString("decision")),
                AlertStatus.valueOf(row.getString("status")),
                customerResponse == null ? null : CustomerResponse.valueOf(customerResponse),
                unassigned ? null : assignedTo,
                row.getString("resolution_notes"),
                instant(row.getTimestamp("resolved_at")),
                unresolved ? null : resolvedBy,
                row.getLong("version"),
                instant(row.getTimestamp("created_at")),
                instant(row.getTimestamp("updated_at")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}

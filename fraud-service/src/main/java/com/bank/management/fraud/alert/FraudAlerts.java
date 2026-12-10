package com.bank.management.fraud.alert;

import com.bank.management.fraud.rule.RiskAssessment;
import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import com.bank.management.fraud.rule.TransferCheck;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Creates alerts (DESIGN §9, "Rules of the workflow").
 *
 * <ul>
 *   <li>REVIEW and BLOCK create an alert, status OPEN. ALLOW never does.</li>
 *   <li>CRITICAL (score ≥ 80) also writes {@code fraud.alert.raised} to the outbox: the ledger
 *       freezes the account. MEDIUM and HIGH only hold the transfer; staff look at them.</li>
 * </ul>
 *
 * <p>{@code MANDATORY}: the alert, its event and the {@code check_requests} row are saved in one
 * transaction. A crash in between leaves none of them, so a retry starts clean.
 *
 * <p>JDBC, not JPA, for now: this is one insert. The alerts API (task 5.5) reads and changes alerts
 * and may bring an entity.
 */
@Component
public class FraudAlerts {
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AlertEvents alertEvents;

    public FraudAlerts(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, AlertEvents alertEvents) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.alertEvents = alertEvents;
    }

    /**
     * @return the new alert's id
     * @throws IllegalArgumentException for an ALLOW: it has no alert
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long raise(TransferCheck check, RiskAssessment assessment, Instant now) {
        if (assessment.decision() == Decision.ALLOW) {
            throw new IllegalArgumentException("ALLOW never creates an alert");
        }
        Severity severity = Objects.requireNonNull(assessment.severity(), "severity");
        long alertId = insert(check, assessment, severity, now);

        if (severity == Severity.CRITICAL) {
            // A new alert is at version 0, like its row.
            alertEvents.raised(alertId, 0, new FraudAlertRaisedEvent(
                    alertId, check.userId(), check.fromAccountId(), check.transferReference(), severity.name()), now);
        }
        return alertId;
    }

    private long insert(TransferCheck check, RiskAssessment assessment, Severity severity, Instant now) {
        String triggeredRules = objectMapper.writeValueAsString(assessment.triggeredRules());
        Timestamp at = Timestamp.from(now);
        KeyHolder keys = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                    """
                    INSERT INTO fraud_alerts (reference, user_id, account_id, transfer_reference, triggered_rules,
                                              risk_score, severity, decision, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, UUID.randomUUID().toString());
            statement.setLong(2, check.userId());
            statement.setLong(3, check.fromAccountId());
            statement.setString(4, check.transferReference());
            statement.setString(5, triggeredRules);
            statement.setInt(6, assessment.score());
            statement.setString(7, severity.name());
            statement.setString(8, assessment.decision().name());
            statement.setTimestamp(9, at);
            statement.setTimestamp(10, at);
            return statement;
        }, keys);
        return Objects.requireNonNull(keys.getKey(), "generated alert id").longValue();
    }
}

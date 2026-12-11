package com.bank.management.fraud.stats;

import com.bank.management.fraud.alert.AlertStatus;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import com.bank.management.fraud.stats.FraudStats.AlertCount;
import com.bank.management.fraud.stats.FraudStats.RuleCount;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/fraud/stats}, ADMIN only (checked in {@code SecurityConfiguration}). Two read-only
 * queries, so they sit here instead of in a service of their own.
 *
 * <p>Over all time, with full scans: fine for this project's volumes. A bank-sized table would need a
 * date range, or counters kept up to date as alerts change.
 */
@RestController
class StatsController {
    static final int TOP_RULES = 5;

    private final JdbcTemplate jdbcTemplate;

    StatsController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/api/fraud/stats")
    FraudStats stats() {
        List<AlertCount> alerts = jdbcTemplate.query(
                "SELECT severity, status, COUNT(*) AS alerts FROM fraud_alerts GROUP BY severity, status",
                (row, number) -> new AlertCount(
                        Severity.valueOf(row.getString("severity")),
                        AlertStatus.valueOf(row.getString("status")),
                        row.getLong("alerts")));
        // triggered_rules is a JSON array per check, e.g. ["HIGH_AMOUNT", "NIGHT_ACTIVITY"]. JSON_TABLE
        // turns each array into rows (one per code), so plain GROUP BY can count them.
        List<RuleCount> topRules = jdbcTemplate.query("""
                SELECT fired.code, COUNT(*) AS times
                FROM check_requests c,
                     JSON_TABLE(c.triggered_rules, '$[*]' COLUMNS (code VARCHAR(50) PATH '$')) AS fired
                GROUP BY fired.code
                ORDER BY times DESC, fired.code
                LIMIT ?
                """, (row, number) -> new RuleCount(row.getString("code"), row.getLong("times")), TOP_RULES);
        return FraudStats.of(alerts, topRules);
    }
}

package com.bank.management.fraud.stats;

import com.bank.management.fraud.alert.AlertStatus;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * {@code GET /api/fraud/stats} (DESIGN §9): how the fraud rules are doing.
 *
 * @param alertsBySeverity  every severity, 0 if none, so a chart doesn't have to guess missing keys
 * @param alertsByStatus    every status, same
 * @param falsePositiveRate FALSE_POSITIVE ÷ resolved alerts, 0 to 1 with 4 decimals (0.2500 = 25 %);
 *                          {@code null} while no alert is resolved: "no data yet" is not "0 %"
 * @param topTriggeredRules the rules that fired most often across all pre-checks, most first
 */
public record FraudStats(
        long totalAlerts,
        Map<Severity, Long> alertsBySeverity,
        Map<AlertStatus, Long> alertsByStatus,
        BigDecimal falsePositiveRate,
        List<RuleCount> topTriggeredRules) {

    /** How many pre-checks a rule fired on. */
    public record RuleCount(String code, long count) {
    }

    /** One row of {@code GROUP BY severity, status}. */
    record AlertCount(Severity severity, AlertStatus status, long count) {
    }

    /**
     * Adds up both breakdowns from the same rows, so they always agree with each other and with
     * {@code totalAlerts} (two separate queries could each see a different moment).
     */
    static FraudStats of(List<AlertCount> counts, List<RuleCount> topRules) {
        Map<Severity, Long> bySeverity = new EnumMap<>(Severity.class);
        for (Severity severity : Severity.values()) {
            bySeverity.put(severity, 0L);
        }
        Map<AlertStatus, Long> byStatus = new EnumMap<>(AlertStatus.class);
        for (AlertStatus status : AlertStatus.values()) {
            byStatus.put(status, 0L);
        }
        long total = 0;
        for (AlertCount count : counts) {
            bySeverity.merge(count.severity(), count.count(), Long::sum);
            byStatus.merge(count.status(), count.count(), Long::sum);
            total += count.count();
        }
        return new FraudStats(total, bySeverity, byStatus, falsePositiveRate(byStatus), List.copyOf(topRules));
    }

    private static BigDecimal falsePositiveRate(Map<AlertStatus, Long> byStatus) {
        long falsePositives = byStatus.get(AlertStatus.FALSE_POSITIVE);
        long resolved = falsePositives + byStatus.get(AlertStatus.CONFIRMED_FRAUD);
        if (resolved == 0) {
            return null;
        }
        return BigDecimal.valueOf(falsePositives).divide(BigDecimal.valueOf(resolved), 4, RoundingMode.HALF_UP);
    }
}

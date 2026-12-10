package com.bank.management.fraud.rule;

import com.bank.management.common.core.error.InvalidFieldException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;

/**
 * NIGHT_ACTIVITY (DESIGN §9): between {@code startHour}:00 and {@code endHour}:00 in the bank's time
 * zone (Casablanca), and the amount is at least {@code minAmount}.
 *
 * <p>The hour is taken in <b>Casablanca time</b>, not UTC: "night" means the customer's night. The
 * offset comes from the JDK's time-zone data (Morocco moved to UTC+0 for good on 2026-09-20), never
 * from a hard-coded "+1" (DESIGN §17).
 *
 * <p>The start hour is included, the end hour is not: 00:00–05:00 covers 00:00 to 04:59:59. A window
 * that crosses midnight works too, for example 22 → 5.
 */
public record NightActivityRule(String code, int weight, int startHour, int endHour, ZoneId zone, BigDecimal minAmount)
        implements FraudRule {

    public NightActivityRule {
        if (startHour == endHour) {
            throw new IllegalArgumentException("startHour and endHour must differ");
        }
    }

    static NightActivityRule from(String code, int weight, RuleParameters parameters) {
        int startHour = parameters.integer("startHour", 0, 23);
        int endHour = parameters.integer("endHour", 0, 23);
        if (startHour == endHour) {
            // An empty window would never fire: surely a typo.
            throw new InvalidFieldException(
                    "parameters.endHour", "Rule " + code + ": parameters.endHour must differ from startHour");
        }
        return new NightActivityRule(
                code, weight, startHour, endHour, parameters.zone("timeZone"), parameters.amount("minAmount"));
    }

    @Override
    public RuleType type() {
        return RuleType.NIGHT_ACTIVITY;
    }

    @Override
    public boolean triggers(TransferCheck check, FraudHistory history, Instant now) {
        return check.amount().compareTo(minAmount) >= 0 && isNight(now);
    }

    boolean isNight(Instant now) {
        int hour = now.atZone(zone).getHour();
        if (startHour < endHour) {
            return hour >= startHour && hour < endHour;
        }
        // Crosses midnight, for example 22 → 5: late evening or early morning.
        return hour >= startHour || hour < endHour;
    }
}

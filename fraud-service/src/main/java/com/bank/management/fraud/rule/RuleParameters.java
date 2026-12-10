package com.bank.management.fraud.rule;

import com.bank.management.common.core.error.InvalidFieldException;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.ZoneId;
import tools.jackson.databind.JsonNode;

/**
 * Reads a rule's {@code parameters} JSON, refusing anything wrong with a clear message.
 *
 * <p>Why so strict: a rule with a missing or silly threshold doesn't crash, it just quietly lets
 * fraud through (or blocks everyone). Better to refuse it when it's saved (task 5.6 turns these
 * errors into a 400) or when it's loaded.
 */
final class RuleParameters {
    /** Money in the bank has 2 decimals (DESIGN §4). */
    private static final int MONEY_SCALE = 2;

    private final String code;
    private final JsonNode json;

    RuleParameters(String code, JsonNode json) {
        this.code = code;
        if (json == null || !json.isObject()) {
            throw invalid("parameters", "must be a JSON object");
        }
        this.json = json;
    }

    /**
     * An amount, written as a string ({@code "20000.00"}) or a whole number ({@code 20000}).
     *
     * <p>Not a decimal JSON number like {@code 2500.5}: on its way through MySQL's JSON type and
     * Jackson that becomes a double, which can't hold every amount exactly. Whole numbers are safe.
     */
    BigDecimal amount(String name) {
        JsonNode node = required(name);
        BigDecimal amount;
        if (node.isString()) {
            try {
                amount = new BigDecimal(node.stringValue());
            } catch (NumberFormatException exception) {
                throw invalid(name, "must be an amount such as \"2000.00\"");
            }
        } else if (node.isIntegralNumber()) {
            amount = new BigDecimal(node.bigIntegerValue());
        } else {
            throw invalid(name, "must be an amount written as a string, such as \"2000.00\"");
        }
        if (amount.signum() <= 0) {
            throw invalid(name, "must be more than 0");
        }
        if (amount.stripTrailingZeros().scale() > MONEY_SCALE) {
            throw invalid(name, "can't have more than 2 decimals");
        }
        return amount.setScale(MONEY_SCALE);
    }

    /** A whole number between {@code min} and {@code max}. */
    int integer(String name, int min, int max) {
        JsonNode node = required(name);
        if (!node.isInt() || node.intValue() < min || node.intValue() > max) {
            throw invalid(name, "must be a whole number from " + min + " to " + max);
        }
        return node.intValue();
    }

    /** A time-zone id such as {@code Africa/Casablanca}. */
    ZoneId zone(String name) {
        JsonNode node = required(name);
        if (!node.isString()) {
            throw invalid(name, "must be a time zone such as \"Africa/Casablanca\"");
        }
        try {
            return ZoneId.of(node.stringValue());
        } catch (DateTimeException exception) {
            throw invalid(name, "is not a known time zone");
        }
    }

    private JsonNode required(String name) {
        JsonNode node = json.get(name);
        if (node == null || node.isNull()) {
            throw invalid(name, "is required");
        }
        return node;
    }

    private InvalidFieldException invalid(String name, String problem) {
        String field = "parameters".equals(name) ? name : "parameters." + name;
        return new InvalidFieldException(field, "Rule " + code + ": " + field + " " + problem);
    }
}

package com.bank.management.fraud.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bank.management.common.core.error.InvalidFieldException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** Task 5.2: a {@code fraud_rules} row becomes the right rule, and bad parameters are refused clearly. */
class FraudRulesTest {
    private final FraudRules fraudRules = new FraudRules(JsonMapper.builder().build());

    /** The exact JSON seeded by V2, so the seed and the parser can't drift apart. */
    @Test
    void buildsEachSeededRule() {
        assertThat(fraudRules.create("HIGH_AMOUNT", "HIGH_AMOUNT", 40, "{\"minAmount\": \"20000.00\"}"))
                .isEqualTo(new HighAmountRule("HIGH_AMOUNT", 40, new BigDecimal("20000.00")));
        assertThat(fraudRules.create("VELOCITY", "VELOCITY", 50, "{\"maxChecks\": 5, \"windowMinutes\": 10}"))
                .isEqualTo(new VelocityRule("VELOCITY", 50, 5, Duration.ofMinutes(10)));
        assertThat(fraudRules.create("NEW_DESTINATION", "NEW_DESTINATION", 30, "{\"minAmount\": \"3000.00\"}"))
                .isEqualTo(new NewDestinationRule("NEW_DESTINATION", 30, new BigDecimal("3000.00")));
        assertThat(fraudRules.create("NIGHT_ACTIVITY", "NIGHT_ACTIVITY", 20,
                "{\"startHour\": 0, \"endHour\": 5, \"timeZone\": \"Africa/Casablanca\", \"minAmount\": \"2000.00\"}"))
                .isEqualTo(new NightActivityRule(
                        "NIGHT_ACTIVITY", 20, 0, 5, ZoneId.of("Africa/Casablanca"), new BigDecimal("2000.00")));
        assertThat(fraudRules.create("REPEATED_FAILURES", "REPEATED_FAILURES", 30,
                "{\"minFailures\": 3, \"windowMinutes\": 60}"))
                .isEqualTo(new RepeatedFailuresRule("REPEATED_FAILURES", 30, 3, Duration.ofMinutes(60)));
    }

    /** Two rules may share a type: a second, stricter threshold with its own code. */
    @Test
    void codeAndTypeAreIndependent() {
        FraudRule rule = fraudRules.create("VERY_HIGH_AMOUNT", "HIGH_AMOUNT", 60, "{\"minAmount\": \"100000\"}");

        assertThat(rule).isInstanceOf(HighAmountRule.class);
        assertThat(rule.code()).isEqualTo("VERY_HIGH_AMOUNT");
        assertThat(((HighAmountRule) rule).minAmount()).isEqualByComparingTo("100000").hasToString("100000.00");
    }

    @ParameterizedTest(name = "{1}: {2}")
    @CsvSource(delimiter = '|', value = {
            "HIGH_AMOUNT | parameters.minAmount | {}",
            "HIGH_AMOUNT | parameters.minAmount | {\"minAmount\": 2500.5}",
            "HIGH_AMOUNT | parameters.minAmount | {\"minAmount\": \"abc\"}",
            "HIGH_AMOUNT | parameters.minAmount | {\"minAmount\": \"0\"}",
            "HIGH_AMOUNT | parameters.minAmount | {\"minAmount\": \"-5.00\"}",
            "HIGH_AMOUNT | parameters.minAmount | {\"minAmount\": \"10.001\"}",
            "HIGH_AMOUNT | parameters | []",
            "HIGH_AMOUNT | parameters | {not json",
            "VELOCITY | parameters.maxChecks | {\"maxChecks\": 0, \"windowMinutes\": 10}",
            "VELOCITY | parameters.windowMinutes | {\"maxChecks\": 5, \"windowMinutes\": \"10\"}",
            "VELOCITY | parameters.windowMinutes | {\"maxChecks\": 5, \"windowMinutes\": 1.5}",
            "NIGHT_ACTIVITY | parameters.startHour | {\"startHour\": 24, \"endHour\": 5, \"timeZone\": \"UTC\", \"minAmount\": \"1\"}",
            "NIGHT_ACTIVITY | parameters.endHour | {\"startHour\": 3, \"endHour\": 3, \"timeZone\": \"UTC\", \"minAmount\": \"1\"}",
            "NIGHT_ACTIVITY | parameters.timeZone | {\"startHour\": 0, \"endHour\": 5, \"timeZone\": \"Mars/Olympus\", \"minAmount\": \"1\"}",
            "REPEATED_FAILURES | parameters.minFailures | {\"windowMinutes\": 60}"})
    void refusesBadParameters(String type, String field, String json) {
        assertThatThrownBy(() -> fraudRules.create("TEST_RULE", type, 10, json))
                .isInstanceOf(InvalidFieldException.class)
                .hasMessageContaining("TEST_RULE")
                .hasMessageContaining(field);
    }

    @Test
    void refusesUnknownTypeAndBadWeight() {
        assertThatThrownBy(() -> fraudRules.create("X", "MOON_PHASE", 10, "{}"))
                .isInstanceOf(InvalidFieldException.class)
                .hasMessageContaining("unknown type MOON_PHASE");
        assertThatThrownBy(() -> fraudRules.create("X", "HIGH_AMOUNT", 0, "{\"minAmount\": \"1\"}"))
                .isInstanceOf(InvalidFieldException.class)
                .hasMessageContaining("weight");
        assertThatThrownBy(() -> fraudRules.create("X", "HIGH_AMOUNT", 101, "{\"minAmount\": \"1\"}"))
                .isInstanceOf(InvalidFieldException.class)
                .hasMessageContaining("weight");
    }
}

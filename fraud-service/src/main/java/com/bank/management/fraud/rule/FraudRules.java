package com.bank.management.fraud.rule;

import com.bank.management.common.core.error.InvalidFieldException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns a {@code fraud_rules} row (type + parameters JSON) into the right {@link FraudRule}.
 *
 * <p>The {@code switch} has no {@code default}: if a value is added to {@link RuleType}, this stops
 * compiling until someone says which class handles it.
 */
public final class FraudRules {
    public static final int MIN_WEIGHT = 1;
    public static final int MAX_WEIGHT = 100;

    private final ObjectMapper objectMapper;

    public FraudRules(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * @throws InvalidFieldException if the type is unknown, the weight is out of 1–100, or a
     *                               parameter is missing or wrong (the message names it)
     */
    public FraudRule create(String code, String type, int weight, String parametersJson) {
        RuleType ruleType = ruleType(code, type);
        if (weight < MIN_WEIGHT || weight > MAX_WEIGHT) {
            throw new InvalidFieldException("weight", "Rule " + code + ": weight must be from 1 to 100");
        }
        RuleParameters parameters = new RuleParameters(code, parse(code, parametersJson));
        return switch (ruleType) {
            case HIGH_AMOUNT -> HighAmountRule.from(code, weight, parameters);
            case VELOCITY -> VelocityRule.from(code, weight, parameters);
            case NEW_DESTINATION -> NewDestinationRule.from(code, weight, parameters);
            case NIGHT_ACTIVITY -> NightActivityRule.from(code, weight, parameters);
            case REPEATED_FAILURES -> RepeatedFailuresRule.from(code, weight, parameters);
        };
    }

    private static RuleType ruleType(String code, String type) {
        try {
            return RuleType.valueOf(type);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new InvalidFieldException("type", "Rule " + code + ": unknown type " + type);
        }
    }

    private JsonNode parse(String code, String parametersJson) {
        if (parametersJson == null) {
            throw new InvalidFieldException("parameters", "Rule " + code + ": parameters are required");
        }
        try {
            return objectMapper.readTree(parametersJson);
        } catch (JacksonException exception) {
            throw new InvalidFieldException("parameters", "Rule " + code + ": parameters are not valid JSON");
        }
    }
}

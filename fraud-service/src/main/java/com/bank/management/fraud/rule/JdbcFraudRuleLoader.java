package com.bank.management.fraud.rule;

import com.bank.management.common.core.error.InvalidFieldException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reads the enabled rules from {@code fraud_rules} for {@link FraudRuleCache}.
 *
 * <p><b>A broken row is skipped, not fatal.</b> The API refuses bad parameters (task 5.6), but a row
 * edited by hand in SQL could still be wrong. Failing the whole pre-check for it would hold every
 * large transfer (fraud "unavailable", §8.5); skipping only that rule keeps the other four working.
 * It is logged as an error so someone fixes it.
 */
public class JdbcFraudRuleLoader implements Supplier<List<FraudRule>> {
    private static final Logger log = LoggerFactory.getLogger(JdbcFraudRuleLoader.class);

    private final JdbcTemplate jdbcTemplate;
    private final FraudRules fraudRules;

    public JdbcFraudRuleLoader(JdbcTemplate jdbcTemplate, FraudRules fraudRules) {
        this.jdbcTemplate = jdbcTemplate;
        this.fraudRules = fraudRules;
    }

    @Override
    public List<FraudRule> get() {
        List<FraudRule> rules = new ArrayList<>();
        jdbcTemplate.query(
                "SELECT code, type, weight, parameters FROM fraud_rules WHERE enabled = TRUE ORDER BY id",
                row -> {
                    String code = row.getString("code");
                    try {
                        rules.add(fraudRules.create(
                                code, row.getString("type"), row.getInt("weight"), row.getString("parameters")));
                    } catch (InvalidFieldException exception) {
                        log.error("Fraud rule {} is skipped until it is fixed: {}", code, exception.getMessage());
                    }
                });
        return rules;
    }
}

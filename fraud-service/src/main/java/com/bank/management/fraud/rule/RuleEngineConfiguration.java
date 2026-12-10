package com.bank.management.fraud.rule;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Wires the rule engine. The rule classes themselves know nothing about Spring, so unit tests build
 * them with plain {@code new}.
 */
@Configuration(proxyBeanMethods = false)
public class RuleEngineConfiguration {

    @Bean
    FraudRules fraudRules(ObjectMapper objectMapper) {
        return new FraudRules(objectMapper);
    }

    @Bean
    FraudHistory fraudHistory(JdbcTemplate jdbcTemplate) {
        return new JdbcFraudHistory(jdbcTemplate);
    }

    @Bean
    FraudRuleCache fraudRuleCache(JdbcTemplate jdbcTemplate, FraudRules fraudRules, Clock clock) {
        return new FraudRuleCache(new JdbcFraudRuleLoader(jdbcTemplate, fraudRules), clock);
    }

    @Bean
    FraudRuleEngine fraudRuleEngine(FraudRuleCache cache, FraudHistory history, Clock clock) {
        return new FraudRuleEngine(cache, history, clock);
    }
}

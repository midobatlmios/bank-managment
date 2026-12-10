package com.bank.management.fraud.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.1: the migrations build the fraud schema of DESIGN §9 and seed its 5 rules, and the database
 * itself refuses rows that break the rules (a weight of 0, an unknown status, ...).
 *
 * <p>Why test constraints in SQL: a bug or a second code path can skip a check written in Java; it
 * can't skip a CHECK constraint. Every test is rolled back.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FraudSchemaTest {
    private static final Timestamp NOW = Timestamp.from(Instant.parse("2026-06-15T10:00:00Z"));

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void migrationsCreateEveryTable() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                String.class);

        assertThat(tables).contains(
                "fraud_rules", "check_requests", "transfer_outcomes", "fraud_alerts",
                "outbox_events", "processed_events", "flyway_schema_history");
    }

    /** The table of DESIGN §9: codes, weights, all enabled. */
    @Test
    void theFiveRulesAreSeeded() {
        List<Map<String, Object>> rules = jdbcTemplate.queryForList(
                "SELECT code, type, weight, enabled FROM fraud_rules ORDER BY id");

        assertThat(rules).extracting(row -> row.get("code")).containsExactly(
                "HIGH_AMOUNT", "VELOCITY", "NEW_DESTINATION", "NIGHT_ACTIVITY", "REPEATED_FAILURES");
        assertThat(rules).extracting(row -> ((Number) row.get("weight")).intValue())
                .containsExactly(40, 50, 30, 20, 30);
        assertThat(rules).allSatisfy(row -> {
            assertThat(row.get("type")).isEqualTo(row.get("code"));
            assertThat(row.get("enabled")).isEqualTo(true);
        });
    }

    /**
     * The thresholds of §9, read back as exact amounts. They are JSON strings on purpose: MySQL's JSON
     * type would store a number as floating point.
     */
    @Test
    void seededParametersMatchTheDesign() {
        assertThat(parameters("HIGH_AMOUNT").get("minAmount").asString()).isEqualTo("20000.00");
        assertThat(new BigDecimal(parameters("NEW_DESTINATION").get("minAmount").asString()))
                .isEqualByComparingTo("3000");

        JsonNode velocity = parameters("VELOCITY");
        assertThat(velocity.get("maxChecks").asInt()).isEqualTo(5);
        assertThat(velocity.get("windowMinutes").asInt()).isEqualTo(10);

        JsonNode night = parameters("NIGHT_ACTIVITY");
        assertThat(night.get("startHour").asInt()).isZero();
        assertThat(night.get("endHour").asInt()).isEqualTo(5);
        assertThat(night.get("timeZone").asString()).isEqualTo("Africa/Casablanca");
        assertThat(night.get("minAmount").asString()).isEqualTo("2000.00");

        JsonNode failures = parameters("REPEATED_FAILURES");
        assertThat(failures.get("minFailures").asInt()).isEqualTo(3);
        assertThat(failures.get("windowMinutes").asInt()).isEqualTo(60);
    }

    @Test
    void ruleCodeIsUnique() {
        assertThatThrownBy(() -> insertRule("HIGH_AMOUNT", "HIGH_AMOUNT", 10, "{}"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void ruleWeightIsBetween1And100() {
        assertCheckViolated("chk_fraud_rules_weight", () -> insertRule("ZERO", "HIGH_AMOUNT", 0, "{}"));
        assertCheckViolated("chk_fraud_rules_weight", () -> insertRule("BIG", "HIGH_AMOUNT", 101, "{}"));
        insertRule("MAX", "HIGH_AMOUNT", 100, "{}");
    }

    @Test
    void ruleTypeMustBeKnown() {
        assertCheckViolated("chk_fraud_rules_type", () -> insertRule("ODD", "MOON_PHASE", 10, "{}"));
    }

    /** A JSON column refuses text that isn't JSON: a broken rule can't be saved. */
    @Test
    void ruleParametersMustBeJson() {
        assertThatThrownBy(() -> insertRule("BROKEN", "HIGH_AMOUNT", 10, "{minAmount: 1"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void checkRequestDecisionAndScoreAreChecked() {
        insertCheckRequest("ALLOW", 0);
        insertCheckRequest("BLOCK", 100);

        assertCheckViolated("chk_check_requests_decision", () -> insertCheckRequest("MAYBE", 10));
        assertCheckViolated("chk_check_requests_score", () -> insertCheckRequest("BLOCK", 101));
    }

    /** A transfer ends once, so its outcome is stored once, even if the event arrives twice. */
    @Test
    void transferOutcomeIsStoredOncePerTransfer() {
        String reference = UUID.randomUUID().toString();
        insertOutcome(reference, "COMPLETED");

        assertThatThrownBy(() -> insertOutcome(reference, "FAILED"))
                .isInstanceOf(DuplicateKeyException.class);
        assertCheckViolated("chk_transfer_outcomes_status",
                () -> insertOutcome(UUID.randomUUID().toString(), "HELD"));
    }

    @Test
    void newAlertIsOpenAtVersionZero() {
        long id = insertAlert("HIGH", "REVIEW");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, version, customer_response, resolved_at FROM fraud_alerts WHERE id = ?", id);
        assertThat(row.get("status")).isEqualTo("OPEN");
        assertThat(((Number) row.get("version")).longValue()).isZero();
        assertThat(row.get("customer_response")).isNull();
        assertThat(row.get("resolved_at")).isNull();
    }

    /** ALLOW never creates an alert, and severities and statuses are the ones of §9. */
    @Test
    void alertValuesAreChecked() {
        assertCheckViolated("chk_fraud_alerts_decision", () -> insertAlert("MEDIUM", "ALLOW"));
        assertCheckViolated("chk_fraud_alerts_severity", () -> insertAlert("LOW", "REVIEW"));

        long id = insertAlert("CRITICAL", "BLOCK");
        assertCheckViolated("chk_fraud_alerts_status",
                () -> jdbcTemplate.update("UPDATE fraud_alerts SET status = 'CLOSED' WHERE id = ?", id));
        assertCheckViolated("chk_fraud_alerts_customer_response", () -> jdbcTemplate.update(
                "UPDATE fraud_alerts SET customer_response = 'NOT_SURE' WHERE id = ?", id));
    }

    /** Resolved and resolved_at go together: no resolved alert without a date, no date on an open one. */
    @Test
    void resolvedAlertHasAResolvedDateAndAResolver() {
        long id = insertAlert("HIGH", "REVIEW");

        assertCheckViolated("chk_fraud_alerts_resolved", () -> jdbcTemplate.update(
                "UPDATE fraud_alerts SET status = 'FALSE_POSITIVE' WHERE id = ?", id));
        assertCheckViolated("chk_fraud_alerts_resolved", () -> jdbcTemplate.update(
                "UPDATE fraud_alerts SET resolved_at = ? WHERE id = ?", NOW, id));

        // Task 5.5: and by whom.
        assertCheckViolated("chk_fraud_alerts_resolved_by", () -> jdbcTemplate.update(
                "UPDATE fraud_alerts SET status = 'FALSE_POSITIVE', resolved_at = ? WHERE id = ?", NOW, id));

        jdbcTemplate.update("UPDATE fraud_alerts SET status = 'FALSE_POSITIVE', resolved_at = ?, resolved_by = 2"
                + " WHERE id = ?", NOW, id);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM fraud_alerts WHERE id = ?", String.class, id))
                .isEqualTo("FALSE_POSITIVE");
    }

    /**
     * Spring does not translate MySQL's CHECK error (code 3819), so the test looks for the
     * constraint's name: it proves <i>which</i> rule stopped the row.
     */
    private static void assertCheckViolated(String constraint, ThrowingCallable statement) {
        assertThatThrownBy(statement)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Check constraint '" + constraint + "' is violated");
    }

    private JsonNode parameters(String code) {
        String json = jdbcTemplate.queryForObject(
                "SELECT parameters FROM fraud_rules WHERE code = ?", String.class, code);
        return objectMapper.readTree(json);
    }

    private void insertRule(String code, String type, int weight, String parameters) {
        jdbcTemplate.update(
                """
                INSERT INTO fraud_rules (code, name, type, parameters, weight, created_at, updated_at)
                VALUES (?, 'Test rule', ?, ?, ?, ?, ?)
                """,
                code, type, parameters, weight, NOW, NOW);
    }

    private void insertCheckRequest(String decision, int score) {
        jdbcTemplate.update(
                """
                INSERT INTO check_requests (transfer_reference, user_id, from_account_id, to_account_id,
                                            amount, decision, score, created_at)
                VALUES (?, 7, 1, 2, 150.00, ?, ?, ?)
                """,
                UUID.randomUUID().toString(), decision, score, NOW);
    }

    private void insertOutcome(String reference, String status) {
        jdbcTemplate.update(
                """
                INSERT INTO transfer_outcomes (transfer_reference, from_account_id, to_account_id, amount,
                                               status, occurred_at)
                VALUES (?, 1, 2, 150.00, ?, ?)
                """,
                reference, status, NOW);
    }

    private long insertAlert(String severity, String decision) {
        String reference = UUID.randomUUID().toString();
        jdbcTemplate.update(
                """
                INSERT INTO fraud_alerts (reference, user_id, account_id, transfer_reference, triggered_rules,
                                          risk_score, severity, decision, created_at, updated_at)
                VALUES (?, 7, 1, ?, '["HIGH_AMOUNT"]', 70, ?, ?, ?, ?)
                """,
                reference, UUID.randomUUID().toString(), severity, decision, NOW, NOW);
        return jdbcTemplate.queryForObject("SELECT id FROM fraud_alerts WHERE reference = ?", Long.class, reference);
    }
}

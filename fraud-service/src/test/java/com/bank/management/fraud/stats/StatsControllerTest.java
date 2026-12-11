package com.bank.management.fraud.stats;

import static com.bank.management.fraud.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.fraud.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.fraud.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.fraud.test.TestJwtConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Task 5.6: {@code GET /api/fraud/stats} (DESIGN §9). Stats cover the whole table, so each test empties it. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestJwtConfiguration.class)
class StatsControllerTest {
    private static final String URL = "/api/fraud/stats";
    private static final Instant NOW = Instant.parse("2026-06-15T13:00:00Z");
    private static final AtomicLong IDS = new AtomicLong(90_000);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void emptyTables() {
        jdbcTemplate.update("DELETE FROM fraud_alerts");
        jdbcTemplate.update("DELETE FROM check_requests");
    }

    @Test
    void countsAlertsAndTheRulesThatFired() throws Exception {
        alert("MEDIUM", "OPEN");
        alert("MEDIUM", "OPEN");
        alert("HIGH", "INVESTIGATING");
        alert("HIGH", "FALSE_POSITIVE");
        alert("CRITICAL", "CONFIRMED_FRAUD");
        alert("CRITICAL", "CONFIRMED_FRAUD");
        alert("CRITICAL", "CONFIRMED_FRAUD");

        check("ALLOW", "[\"HIGH_AMOUNT\"]");
        check("REVIEW", "[\"HIGH_AMOUNT\", \"NEW_DESTINATION\"]");
        check("REVIEW", "[\"HIGH_AMOUNT\", \"NIGHT_ACTIVITY\"]");
        check("ALLOW", "[\"NEW_DESTINATION\"]");
        check("ALLOW", "[]");
        check("BLOCK", "[\"VELOCITY\", \"REPEATED_FAILURES\", \"AN_ADMIN_RULE\"]");

        JsonNode stats = stats();

        assertThat(stats.get("totalAlerts").asLong()).isEqualTo(7);
        JsonNode bySeverity = stats.get("alertsBySeverity");
        assertThat(bySeverity.get("MEDIUM").asLong()).isEqualTo(2);
        assertThat(bySeverity.get("HIGH").asLong()).isEqualTo(2);
        assertThat(bySeverity.get("CRITICAL").asLong()).isEqualTo(3);
        JsonNode byStatus = stats.get("alertsByStatus");
        assertThat(byStatus.get("OPEN").asLong()).isEqualTo(2);
        assertThat(byStatus.get("INVESTIGATING").asLong()).isEqualTo(1);
        assertThat(byStatus.get("CONFIRMED_FRAUD").asLong()).isEqualTo(3);
        assertThat(byStatus.get("FALSE_POSITIVE").asLong()).isEqualTo(1);
        // 1 false positive out of 4 resolved alerts. Open ones don't count: nobody decided yet.
        assertThat(stats.get("falsePositiveRate").decimalValue()).isEqualByComparingTo("0.25");

        // The 5 most frequent, most first; a tie goes by code. ALLOW answers count too: the rule fired.
        List<String> top = new ArrayList<>();
        stats.get("topTriggeredRules").forEach(rule ->
                top.add(rule.get("code").asString() + "=" + rule.get("count").asLong()));
        assertThat(top).containsExactly(
                "HIGH_AMOUNT=3", "NEW_DESTINATION=2", "AN_ADMIN_RULE=1", "NIGHT_ACTIVITY=1", "REPEATED_FAILURES=1");
    }

    @Test
    void withNothingYetEveryCountIsZeroAndTheRateIsUnknown() throws Exception {
        JsonNode stats = stats();

        assertThat(stats.get("totalAlerts").asLong()).isZero();
        assertThat(stats.get("alertsBySeverity").propertyNames()).containsExactly("MEDIUM", "HIGH", "CRITICAL");
        stats.get("alertsBySeverity").forEach(count -> assertThat(count.asLong()).isZero());
        assertThat(stats.get("alertsByStatus").propertyNames())
                .containsExactly("OPEN", "INVESTIGATING", "CONFIRMED_FRAUD", "FALSE_POSITIVE");
        stats.get("alertsByStatus").forEach(count -> assertThat(count.asLong()).isZero());
        // No resolved alert: "no data", not "0 % false positives".
        assertThat(stats.get("falsePositiveRate").isNull()).isTrue();
        assertThat(stats.get("topTriggeredRules")).isEmpty();

        // Open alerts alone don't make a rate either.
        alert("HIGH", "OPEN");
        assertThat(stats().get("falsePositiveRate").isNull()).isTrue();
    }

    @Test
    void onlyAdminsSeeStats() throws Exception {
        mockMvc.perform(get(URL).with(asEmployee(2))).andExpect(status().isForbidden());
        mockMvc.perform(get(URL).with(asCustomer(3))).andExpect(status().isForbidden());
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    private JsonNode stats() throws Exception {
        String body = mockMvc.perform(get(URL).with(asAdmin(1)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    /** An alert in the given state; a resolved one says when and by whom (the table requires it). */
    private void alert(String severity, String status) {
        boolean resolved = "CONFIRMED_FRAUD".equals(status) || "FALSE_POSITIVE".equals(status);
        long id = IDS.incrementAndGet();
        jdbcTemplate.update("""
                INSERT INTO fraud_alerts (reference, user_id, account_id, transfer_reference, triggered_rules,
                    risk_score, severity, decision, status, resolved_at, resolved_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, JSON_ARRAY('HIGH_AMOUNT'), 70, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID().toString(), id, id, UUID.randomUUID().toString(), severity,
                "CRITICAL".equals(severity) ? "BLOCK" : "REVIEW", status,
                resolved ? Timestamp.from(NOW) : null, resolved ? 2L : null,
                Timestamp.from(NOW), Timestamp.from(NOW));
    }

    private void check(String decision, String triggeredRules) {
        long id = IDS.incrementAndGet();
        jdbcTemplate.update("""
                INSERT INTO check_requests (transfer_reference, user_id, from_account_id, to_account_id, amount,
                    decision, score, triggered_rules, created_at)
                VALUES (?, 7, ?, ?, 25000.00, ?, 0, ?, ?)
                """, UUID.randomUUID().toString(), id, id + 1, decision, triggeredRules, Timestamp.from(NOW));
    }
}

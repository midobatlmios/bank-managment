package com.bank.management.fraud.admin;

import static com.bank.management.fraud.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.fraud.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.fraud.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.web.security.ServiceKeyFilter;
import com.bank.management.common.web.security.ServiceKeyProperties;
import com.bank.management.fraud.rule.FraudRuleCache;
import com.bank.management.fraud.test.TestClock;
import com.bank.management.fraud.test.TestJwtConfiguration;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.6: {@code /api/fraud/rules} end to end, and the pre-check using what admins change.
 *
 * <p>The pre-checks run at 13:00 UTC (not night) from fresh accounts (no VELOCITY, no history), so a
 * 25,000.00 transfer fires exactly HIGH_AMOUNT (40) and NEW_DESTINATION (30): score 70, REVIEW.
 *
 * <p>The clock is pinned, so the 60-second rule cache never expires during a test: when a check sees
 * a change, it is because the API emptied the cache, not because time passed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestJwtConfiguration.class)
class RuleControllerTest {
    private static final String URL = "/api/fraud/rules";
    private static final String CHECK_URL = "/internal/fraud/check";
    private static final String LEDGER = "ledger-service";
    private static final Instant DAYTIME = Instant.parse("2026-06-15T13:00:00Z");
    private static final long ADMIN = 1;
    private static final AtomicLong ACCOUNTS = new AtomicLong(30_000);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ServiceKeyProperties serviceKeys;

    @Autowired
    private FraudRuleCache cache;

    @Autowired
    private TestClock clock;

    /** Every test starts from the 5 seeded rules, whatever the previous test changed. */
    @BeforeEach
    void seededRulesAtDaytime() {
        jdbcTemplate.update("DELETE FROM fraud_rules");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V2__seed_fraud_rules.sql"))
                .execute(dataSource);
        cache.evict();
        clock.pinAt(DAYTIME);
    }

    // ---------------------------------------------------------------- the "Done when" of task 5.6

    @Test
    void aWeightChangeIsUsedByTheVeryNextCheck() throws Exception {
        check("25000.00")
                .andExpect(jsonPath("$.score").value(70))
                .andExpect(jsonPath("$.decision").value("REVIEW"));

        long id = ruleId("HIGH_AMOUNT");
        perform(put(URL + "/" + id).content(update("High amount", "{\"minAmount\": \"20000.00\"}", 60, 0)),
                asAdmin(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weight").value(60))
                .andExpect(jsonPath("$.version").value(1));

        // 60 + 30 = 90: BLOCK. Same pinned second, so only the emptied cache explains it.
        JsonNode answer = json(check("25000.00")
                .andExpect(jsonPath("$.score").value(90))
                .andExpect(jsonPath("$.decision").value("BLOCK")));
        assertThat(codes(answer.get("triggeredRules"))).containsExactlyInAnyOrder("HIGH_AMOUNT", "NEW_DESTINATION");
    }

    // ---------------------------------------------------------------- read

    @Test
    void adminSeesEveryRuleWithItsParameters() throws Exception {
        disable(ruleId("VELOCITY"));

        JsonNode rules = json(perform(get(URL), asAdmin(ADMIN)).andExpect(status().isOk()));
        List<String> codes = new ArrayList<>();
        rules.forEach(rule -> codes.add(rule.get("code").asString()));
        assertThat(codes).containsExactly(
                "HIGH_AMOUNT", "VELOCITY", "NEW_DESTINATION", "NIGHT_ACTIVITY", "REPEATED_FAILURES");

        JsonNode night = rules.get(3);
        assertThat(night.get("type").asString()).isEqualTo("NIGHT_ACTIVITY");
        assertThat(night.get("weight").asInt()).isEqualTo(20);
        assertThat(night.get("enabled").asBoolean()).isTrue();
        // The parameters are a JSON object, not a string to parse again.
        assertThat(night.get("parameters").get("timeZone").asString()).isEqualTo("Africa/Casablanca");
        assertThat(night.get("parameters").get("minAmount").asString()).isEqualTo("2000.00");
        // Disabled rules are listed too: an admin must be able to find them to turn them back on.
        assertThat(rules.get(1).get("enabled").asBoolean()).isFalse();

        perform(get(URL + "/" + ruleId("HIGH_AMOUNT")), asAdmin(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("HIGH_AMOUNT"))
                .andExpect(jsonPath("$.parameters.minAmount").value("20000.00"));
    }

    @Test
    void onlyAdminsMayReadOrChangeRules() throws Exception {
        long id = ruleId("HIGH_AMOUNT");
        for (RequestPostProcessor staffOrCustomer : List.of(asEmployee(2), asCustomer(3))) {
            perform(get(URL), staffOrCustomer).andExpect(status().isForbidden());
            perform(get(URL + "/" + id), staffOrCustomer).andExpect(status().isForbidden());
            perform(post(URL).content(create("SOMETHING", "HIGH_AMOUNT", "{\"minAmount\": \"1.00\"}", 10)),
                    staffOrCustomer).andExpect(status().isForbidden());
            perform(put(URL + "/" + id).content(update("High amount", "{\"minAmount\": \"1.00\"}", 100, 0)),
                    staffOrCustomer).andExpect(status().isForbidden());
            perform(put(URL + "/" + id + "/disable"), staffOrCustomer).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());

        assertThat(rule(id).get("weight").asInt()).isEqualTo(40);
        assertThat(rule(id).get("enabled").asBoolean()).isTrue();
    }

    @Test
    void unknownRuleIsNotFound() throws Exception {
        String missing = URL + "/" + Long.MAX_VALUE;
        perform(get(missing), asAdmin(ADMIN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        perform(put(missing).content(update("X", "{\"minAmount\": \"1.00\"}", 10, 0)), asAdmin(ADMIN))
                .andExpect(status().isNotFound());
        perform(put(missing + "/enable"), asAdmin(ADMIN)).andExpect(status().isNotFound());
        perform(put(missing + "/disable"), asAdmin(ADMIN)).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- create

    @Test
    void aNewRuleRunsInTheNextCheck() throws Exception {
        // A second rule of an existing type, with its own threshold: the reason `type` exists.
        JsonNode created = json(perform(post(URL)
                        .content(create("VERY_HIGH_AMOUNT", "HIGH_AMOUNT", "{\"minAmount\": \"100000.00\"}", 25)),
                asAdmin(ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("VERY_HIGH_AMOUNT"))
                .andExpect(jsonPath("$.type").value("HIGH_AMOUNT"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.version").value(0)));
        assertThat(created.get("id").asLong()).isEqualTo(ruleId("VERY_HIGH_AMOUNT"));

        // 40 + 30 + 25 = 95.
        JsonNode answer = json(check("150000.00").andExpect(jsonPath("$.score").value(95)));
        assertThat(codes(answer.get("triggeredRules")))
                .containsExactlyInAnyOrder("HIGH_AMOUNT", "NEW_DESTINATION", "VERY_HIGH_AMOUNT");
        // Below its threshold it stays quiet.
        check("25000.00").andExpect(jsonPath("$.score").value(70));
    }

    @Test
    void aRuleCanBeCreatedSwitchedOff() throws Exception {
        perform(post(URL).content("""
                {"code": "SMALL_AMOUNT", "name": "Trial", "type": "HIGH_AMOUNT",
                 "parameters": {"minAmount": "10.00"}, "weight": 100, "enabled": false}
                """), asAdmin(ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.enabled").value(false));

        check("25000.00").andExpect(jsonPath("$.score").value(70));
    }

    @Test
    void aCodeIsUsedOnce() throws Exception {
        perform(post(URL).content(create("HIGH_AMOUNT", "HIGH_AMOUNT", "{\"minAmount\": \"5.00\"}", 99)),
                asAdmin(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE"))
                .andExpect(jsonPath("$.errors[0].field").value("code"));

        assertThat(rule(ruleId("HIGH_AMOUNT")).get("weight").asInt()).isEqualTo(40);
    }

    @Test
    void wrongRulesAreRefusedWithTheFieldToFix() throws Exception {
        // An amount as a decimal JSON number: it would pass through a double and could lose cents.
        refused(create("X_AMOUNT", "HIGH_AMOUNT", "{\"minAmount\": 2500.5}", 10), "parameters.minAmount");
        refused(create("X_AMOUNT", "HIGH_AMOUNT", "{\"minAmount\": \"-5.00\"}", 10), "parameters.minAmount");
        refused(create("X_VELOCITY", "VELOCITY", "{\"maxChecks\": 5}", 10), "parameters.windowMinutes");
        refused(create("X_NIGHT", "NIGHT_ACTIVITY",
                "{\"startHour\": 0, \"endHour\": 5, \"timeZone\": \"Mars/Olympus\", \"minAmount\": \"1.00\"}", 10),
                "parameters.timeZone");
        refused(create("X_AMOUNT", "HIGH_AMOUNT", "[\"20000.00\"]", 10), "parameters");
        refused(create("X_AMOUNT", "HIGH_AMOUNT", "{\"minAmount\": \"1.00\"}", 0), "weight");
        refused(create("X_AMOUNT", "HIGH_AMOUNT", "{\"minAmount\": \"1.00\"}", 101), "weight");
        refused(create("lower_case", "HIGH_AMOUNT", "{\"minAmount\": \"1.00\"}", 10), "code");
        perform(post(URL).content(create("X_AMOUNT", "NOT_A_TYPE", "{\"minAmount\": \"1.00\"}", 10)),
                asAdmin(ADMIN)).andExpect(status().isBadRequest());

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM fraud_rules", Integer.class)).isEqualTo(5);

        // A change is checked the same way, and a refused change leaves the rule as it was.
        long id = ruleId("VELOCITY");
        perform(put(URL + "/" + id).content(update("Many transfers", "{\"maxChecks\": 0, \"windowMinutes\": 10}", 50, 0)),
                asAdmin(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("parameters.maxChecks"));
        JsonNode velocity = rule(id);
        assertThat(velocity.get("parameters").get("maxChecks").asInt()).isEqualTo(5);
        assertThat(velocity.get("version").asLong()).isZero();
    }

    // ---------------------------------------------------------------- update: two admins at once

    @Test
    void aChangeBasedOnAnOldVersionIsAConflict() throws Exception {
        long id = ruleId("NEW_DESTINATION");
        // Both admins read version 0. The first saves; the second would silently undo it.
        perform(put(URL + "/" + id).content(update("New destination", "{\"minAmount\": \"5000.00\"}", 30, 0)),
                asAdmin(ADMIN)).andExpect(status().isOk());
        perform(put(URL + "/" + id).content(update("New payee", "{\"minAmount\": \"3000.00\"}", 10, 0)),
                asAdmin(2_000))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        JsonNode rule = rule(id);
        assertThat(rule.get("name").asString()).isEqualTo("New destination");
        assertThat(rule.get("parameters").get("minAmount").asString()).isEqualTo("5000.00");
        assertThat(rule.get("weight").asInt()).isEqualTo(30);
        assertThat(rule.get("version").asLong()).isEqualTo(1);
        // The check uses the first admin's threshold: 4,000 is no longer "new destination" enough.
        check("4000.00").andExpect(jsonPath("$.score").value(0));
    }

    // ---------------------------------------------------------------- enable / disable

    @Test
    void aDisabledRuleStopsFiringUntilEnabledAgain() throws Exception {
        long id = ruleId("NEW_DESTINATION");

        disable(id).andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.version").value(1));
        JsonNode answer = json(check("25000.00")
                .andExpect(jsonPath("$.score").value(40))
                .andExpect(jsonPath("$.decision").value("ALLOW")));
        assertThat(codes(answer.get("triggeredRules"))).containsExactly("HIGH_AMOUNT");

        // Asking again changes nothing (no new version).
        disable(id).andExpect(jsonPath("$.version").value(1));

        perform(put(URL + "/" + id + "/enable"), asAdmin(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.version").value(2));
        check("25000.00").andExpect(jsonPath("$.score").value(70));
    }

    @Test
    void aBrokenRowCannotBeEnabled() throws Exception {
        // Written by hand in SQL, so nothing checked it.
        jdbcTemplate.update("""
                INSERT INTO fraud_rules (code, name, type, parameters, weight, enabled, created_at, updated_at)
                VALUES ('HAND_MADE', 'Typo', 'HIGH_AMOUNT', '{"minAmout": "100.00"}', 10, FALSE, ?, ?)
                """, Timestamp.from(DAYTIME), Timestamp.from(DAYTIME));

        perform(put(URL + "/" + ruleId("HAND_MADE") + "/enable"), asAdmin(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("parameters.minAmount"));
        assertThat(rule(ruleId("HAND_MADE")).get("enabled").asBoolean()).isFalse();
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions disable(long id) throws Exception {
        return perform(put(URL + "/" + id + "/disable"), asAdmin(ADMIN)).andExpect(status().isOk());
    }

    private void refused(String body, String field) throws Exception {
        perform(post(URL).content(body), asAdmin(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    /** A pre-check from two fresh accounts, as the ledger sends it. */
    private ResultActions check(String amount) throws Exception {
        String body = """
                {"transferReference": "%s", "userId": 7, "fromAccountId": %d, "toAccountId": %d, "amount": %s}
                """.formatted(UUID.randomUUID(), ACCOUNTS.incrementAndGet(), ACCOUNTS.incrementAndGet(), amount);
        return mockMvc.perform(post(CHECK_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header(ServiceKeyFilter.SERVICE_NAME_HEADER, LEDGER)
                        .header(ServiceKeyFilter.SERVICE_KEY_HEADER, serviceKeys.callers().get(LEDGER).key()))
                .andExpect(status().isOk());
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, RequestPostProcessor auth) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).with(auth));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private JsonNode rule(long id) throws Exception {
        return json(perform(get(URL + "/" + id), asAdmin(ADMIN)).andExpect(status().isOk()));
    }

    private long ruleId(String code) {
        return jdbcTemplate.queryForObject("SELECT id FROM fraud_rules WHERE code = ?", Long.class, code);
    }

    private static List<String> codes(JsonNode array) {
        List<String> codes = new ArrayList<>();
        array.forEach(code -> codes.add(code.asString()));
        return codes;
    }

    private static String create(String code, String type, String parameters, int weight) {
        return """
                {"code": "%s", "name": "A rule", "type": "%s", "parameters": %s, "weight": %d}
                """.formatted(code, type, parameters, weight);
    }

    private static String update(String name, String parameters, int weight, long version) {
        return """
                {"name": "%s", "parameters": %s, "weight": %d, "version": %d}
                """.formatted(name, parameters, weight, version);
    }
}

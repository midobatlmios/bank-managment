package com.bank.management.fraud.alert;

import static com.bank.management.fraud.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.fraud.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.fraud.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.fraud.test.TestClock;
import com.bank.management.fraud.test.TestJwtConfiguration;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.5: {@code /api/fraud/alerts} end to end, with real tokens, commits and outbox rows (DESIGN §9).
 *
 * <p>Alerts are inserted straight into the table, so each test starts from exactly the state it needs.
 * Each test uses its own customer id, so "my alerts" and the list filters see only its rows.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestJwtConfiguration.class)
class AlertControllerTest {
    private static final String URL = "/api/fraud/alerts";
    private static final Instant NOW = Instant.parse("2026-06-15T13:00:00Z");
    private static final long ADMIN = 1;
    private static final long EMPLOYEE = 2;
    private static final AtomicLong CUSTOMERS = new AtomicLong(70_000);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestClock clock;

    private long customer;

    @BeforeEach
    void setUp() {
        customer = CUSTOMERS.incrementAndGet();
        clock.pinAt(NOW);
    }

    // ---------------------------------------------------------------- list and get (staff)

    @Test
    void staffListNewestFirstFilteredByStatusAndSeverity() throws Exception {
        long older = alert(customer, "HIGH", "OPEN", NOW.minus(Duration.ofHours(2)));
        long newer = alert(customer, "HIGH", "OPEN", NOW.minus(Duration.ofHours(1)));
        alert(customer, "MEDIUM", "OPEN", NOW);
        alert(customer, "HIGH", "INVESTIGATING", NOW);

        // Other tests' alerts are in the table too: keep only this customer's.
        JsonNode page = json(perform(get(URL).param("status", "OPEN").param("severity", "HIGH")
                .param("size", "100"), asEmployee(EMPLOYEE)).andExpect(status().isOk()));
        List<Long> mine = new ArrayList<>();
        for (JsonNode alert : page.get("content")) {
            assertThat(alert.get("status").asString()).isEqualTo("OPEN");
            assertThat(alert.get("severity").asString()).isEqualTo("HIGH");
            if (alert.get("userId").asLong() == customer) {
                mine.add(alert.get("id").asLong());
            }
        }
        assertThat(mine).containsExactly(newer, older);
        assertThat(page.get("size").asInt()).isEqualTo(100);
        assertThat(page.get("totalElements").asLong()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void listIsPaged() throws Exception {
        for (int i = 0; i < 3; i++) {
            alert(customer, "MEDIUM", "OPEN", NOW);
        }
        JsonNode page = json(perform(get(URL).param("page", "1").param("size", "2"), asAdmin(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2)));
        // Other tests' alerts are in the table too, so the total is at least 3, not exactly 3.
        long total = page.get("totalElements").asLong();
        assertThat(total).isGreaterThanOrEqualTo(3);
        assertThat(page.get("totalPages").asInt()).isEqualTo((int) ((total + 1) / 2));
        assertThat(page.get("content")).hasSize((int) Math.min(2, total - 2));
        perform(get(URL).param("size", "101"), asAdmin(ADMIN)).andExpect(status().isBadRequest());
        perform(get(URL).param("status", "NOT_A_STATUS"), asAdmin(ADMIN)).andExpect(status().isBadRequest());
    }

    @Test
    void staffSeeEverythingAboutOneAlert() throws Exception {
        long id = alert(customer, "HIGH", "OPEN", NOW);

        perform(get(URL + "/" + id), asEmployee(EMPLOYEE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.userId").value(customer))
                .andExpect(jsonPath("$.riskScore").value(70))
                .andExpect(jsonPath("$.triggeredRules[0]").value("HIGH_AMOUNT"))
                .andExpect(jsonPath("$.decision").value("REVIEW"))
                .andExpect(jsonPath("$.status").value("OPEN"));
        perform(get(URL + "/" + Long.MAX_VALUE), asEmployee(EMPLOYEE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void customersCannotUseStaffEndpoints() throws Exception {
        long id = alert(customer, "HIGH", "OPEN", NOW);

        perform(get(URL), asCustomer(customer)).andExpect(status().isForbidden());
        perform(get(URL + "/" + id), asCustomer(customer)).andExpect(status().isForbidden());
        perform(put(URL + "/" + id + "/resolve").content(resolveBody("FALSE_POSITIVE")), asCustomer(customer))
                .andExpect(status().isForbidden());
        perform(put(URL + "/" + id + "/assign").content("{\"assigneeId\":2}"), asCustomer(customer))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- my alerts (customer)

    @Test
    void customerSeesOnlyTheirOwnAlertsWithoutTheScoreOrRules() throws Exception {
        long mine = alert(customer, "HIGH", "OPEN", NOW);
        alert(customer + 1_000_000, "HIGH", "OPEN", NOW);

        perform(get(URL + "/my"), asCustomer(customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(mine))
                .andExpect(jsonPath("$.content[0].severity").value("HIGH"))
                // What a fraudster must not learn.
                .andExpect(jsonPath("$.content[0].riskScore").doesNotExist())
                .andExpect(jsonPath("$.content[0].triggeredRules").doesNotExist())
                .andExpect(jsonPath("$.content[0].resolutionNotes").doesNotExist())
                .andExpect(jsonPath("$.content[0].assignedTo").doesNotExist());
        perform(get(URL + "/my"), asEmployee(EMPLOYEE)).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- assign (admin)

    @Test
    void adminAssignsAnAlertAndTheAssigneeIsTold() throws Exception {
        long id = alert(customer, "HIGH", "OPEN", NOW);
        clock.pinAt(NOW.plus(Duration.ofMinutes(5)));

        perform(put(URL + "/" + id + "/assign").content("{\"assigneeId\":2}"), asAdmin(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INVESTIGATING"))
                .andExpect(jsonPath("$.assignedTo").value(2));

        Map<String, Object> event = singleEvent(id, "fraud.alert.assigned");
        assertThat(((Number) event.get("aggregate_version")).longValue()).isEqualTo(1);
        JsonNode payload = objectMapper.readTree((String) event.get("payload")).get("payload");
        assertThat(payload.get("alertId").asLong()).isEqualTo(id);
        assertThat(payload.get("assignedTo").asLong()).isEqualTo(2);
        assertThat(payload.get("severity").asString()).isEqualTo("HIGH");
        assertThat(payload.get("transferRef").asString()).isEqualTo(transferRef(id));

        perform(put(URL + "/" + id + "/assign").content("{\"assigneeId\":2}"), asEmployee(EMPLOYEE))
                .andExpect(status().isForbidden());
        perform(put(URL + "/" + id + "/assign").content("{}"), asAdmin(ADMIN)).andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- resolve (staff)

    @Test
    void resolvingRecordsWhoWhenAndWhyAndTellsTheLedger() throws Exception {
        long id = alert(customer, "HIGH", "INVESTIGATING", NOW);
        Instant later = NOW.plus(Duration.ofMinutes(30));
        clock.pinAt(later);

        perform(put(URL + "/" + id + "/resolve").content(resolveBody("FALSE_POSITIVE")), asEmployee(EMPLOYEE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FALSE_POSITIVE"))
                .andExpect(jsonPath("$.resolvedBy").value(EMPLOYEE))
                .andExpect(jsonPath("$.resolutionNotes").value("Customer called, known payee"));
        assertThat(jdbcTemplate.queryForObject("SELECT resolved_at FROM fraud_alerts WHERE id = ?",
                Timestamp.class, id).toInstant()).isEqualTo(later);

        JsonNode payload = objectMapper.readTree(
                (String) singleEvent(id, "fraud.alert.resolved").get("payload")).get("payload");
        assertThat(payload.get("outcome").asString()).isEqualTo("FALSE_POSITIVE");
        assertThat(payload.get("userId").asLong()).isEqualTo(customer);
        assertThat(payload.get("accountId").asLong()).isEqualTo(accountId(id));
        assertThat(payload.get("transferRef").asString()).isEqualTo(transferRef(id));
    }

    @Test
    void aResolvedAlertIsFinal() throws Exception {
        long id = alert(customer, "CRITICAL", "OPEN", NOW);
        perform(put(URL + "/" + id + "/resolve").content(resolveBody("CONFIRMED_FRAUD")), asAdmin(ADMIN))
                .andExpect(status().isOk());

        perform(put(URL + "/" + id + "/resolve").content(resolveBody("FALSE_POSITIVE")), asAdmin(ADMIN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        perform(put(URL + "/" + id + "/assign").content("{\"assigneeId\":2}"), asAdmin(ADMIN))
                .andExpect(status().isConflict());
        perform(put(URL + "/" + id + "/customer-response").content(responseBody("DENIED_BY_CUSTOMER")),
                asCustomer(customer)).andExpect(status().isConflict());

        // Only the first decision reached the ledger.
        assertThat(events(id, "fraud.alert.resolved")).hasSize(1);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM fraud_alerts WHERE id = ?", String.class, id))
                .isEqualTo("CONFIRMED_FRAUD");
    }

    @Test
    void resolveNeedsAValidOutcomeAndNotes() throws Exception {
        long id = alert(customer, "HIGH", "OPEN", NOW);

        perform(put(URL + "/" + id + "/resolve").content("{\"status\":\"FALSE_POSITIVE\",\"notes\":\" \"}"),
                asAdmin(ADMIN)).andExpect(status().isBadRequest());
        // OPEN is a status, but not a way to end an alert.
        perform(put(URL + "/" + id + "/resolve").content("{\"status\":\"OPEN\",\"notes\":\"x\"}"), asAdmin(ADMIN))
                .andExpect(status().isBadRequest());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM fraud_alerts WHERE id = ?", String.class, id))
                .isEqualTo("OPEN");
    }

    // ---------------------------------------------------------------- customer response

    @Test
    void customerConfirmsItWasThem() throws Exception {
        long id = alert(customer, "HIGH", "OPEN", NOW);

        perform(put(URL + "/" + id + "/customer-response").content(responseBody("CONFIRMED_BY_CUSTOMER")),
                asCustomer(customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerResponse").value("CONFIRMED_BY_CUSTOMER"))
                .andExpect(jsonPath("$.severity").value("HIGH"))
                // Staff still decide.
                .andExpect(jsonPath("$.status").value("OPEN"));
        assertThat(events(id, "fraud.alert.raised")).isEmpty();
    }

    /** DENIED raises the alert to CRITICAL and asks the ledger to freeze the account. */
    @Test
    void customerDeniesItWasThem() throws Exception {
        long id = alert(customer, "MEDIUM", "OPEN", NOW);

        perform(put(URL + "/" + id + "/customer-response").content(responseBody("DENIED_BY_CUSTOMER")),
                asCustomer(customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.severity").value("CRITICAL"));

        Map<String, Object> event = singleEvent(id, "fraud.alert.raised");
        assertThat(((Number) event.get("aggregate_version")).longValue()).isEqualTo(1);
        JsonNode payload = objectMapper.readTree((String) event.get("payload")).get("payload");
        assertThat(payload.get("severity").asString()).isEqualTo("CRITICAL");
        assertThat(payload.get("accountId").asLong()).isEqualTo(accountId(id));
        assertThat(payload.get("userId").asLong()).isEqualTo(customer);
    }

    /** Already CRITICAL: the freeze was asked for at the pre-check, so no second event. */
    @Test
    void denyingAnAlreadyCriticalAlertSendsNoSecondFreeze() throws Exception {
        long id = alert(customer, "CRITICAL", "OPEN", NOW);

        perform(put(URL + "/" + id + "/customer-response").content(responseBody("DENIED_BY_CUSTOMER")),
                asCustomer(customer)).andExpect(status().isOk());

        assertThat(events(id, "fraud.alert.raised")).isEmpty();
    }

    /** Done when: "answer only once". */
    @Test
    void customerAnswersOnlyOnce() throws Exception {
        long id = alert(customer, "HIGH", "OPEN", NOW);
        perform(put(URL + "/" + id + "/customer-response").content(responseBody("CONFIRMED_BY_CUSTOMER")),
                asCustomer(customer)).andExpect(status().isOk());

        // Changing their mind, or the same answer again: both refused.
        perform(put(URL + "/" + id + "/customer-response").content(responseBody("DENIED_BY_CUSTOMER")),
                asCustomer(customer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        perform(put(URL + "/" + id + "/customer-response").content(responseBody("CONFIRMED_BY_CUSTOMER")),
                asCustomer(customer)).andExpect(status().isConflict());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT customer_response FROM fraud_alerts WHERE id = ?", String.class, id))
                .isEqualTo("CONFIRMED_BY_CUSTOMER");
        assertThat(events(id, "fraud.alert.raised")).isEmpty();
    }

    /** Two answers at the same moment: the row lock lets exactly one through. */
    @Test
    void twoAnswersAtOnceOnlyOneWins() throws Exception {
        long id = alert(customer, "MEDIUM", "OPEN", NOW);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> answers = new ArrayList<>();
            for (String response : List.of("DENIED_BY_CUSTOMER", "CONFIRMED_BY_CUSTOMER")) {
                Callable<Integer> call = () -> {
                    start.await();
                    return perform(put(URL + "/" + id + "/customer-response").content(responseBody(response)),
                            asCustomer(customer)).andReturn().getResponse().getStatus();
                };
                answers.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> answer : answers) {
                statuses.add(answer.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbcTemplate.queryForObject("SELECT version FROM fraud_alerts WHERE id = ?", Long.class, id))
                .isEqualTo(1);
    }

    /** Someone else's alert looks exactly like one that doesn't exist. */
    @Test
    void customerCannotAnswerSomeoneElsesAlert() throws Exception {
        long id = alert(customer + 1_000_000, "HIGH", "OPEN", NOW);

        perform(put(URL + "/" + id + "/customer-response").content(responseBody("DENIED_BY_CUSTOMER")),
                asCustomer(customer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        perform(put(URL + "/" + id + "/customer-response").content(responseBody("DENIED_BY_CUSTOMER")),
                asEmployee(EMPLOYEE)).andExpect(status().isForbidden());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT customer_response FROM fraud_alerts WHERE id = ?", String.class, id)).isNull();
        perform(put(URL + "/" + id + "/customer-response").content("{\"response\":\"MAYBE\"}"),
                asCustomer(customer)).andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions perform(MockHttpServletRequestBuilder request,
            org.springframework.test.web.servlet.request.RequestPostProcessor auth) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).with(auth));
    }

    private JsonNode json(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static String resolveBody(String outcome) {
        String notes = "CONFIRMED_FRAUD".equals(outcome) ? "Card stolen, customer confirmed by phone"
                : "Customer called, known payee";
        return "{\"status\":\"" + outcome + "\",\"notes\":\"" + notes + "\"}";
    }

    private static String responseBody(String response) {
        return "{\"response\":\"" + response + "\"}";
    }

    /** An alert as the pre-check would have saved it, in the given state. */
    private long alert(long userId, String severity, String status, Instant createdAt) {
        String decision = "CRITICAL".equals(severity) ? "BLOCK" : "REVIEW";
        int score = switch (severity) {
            case "MEDIUM" -> 50;
            case "HIGH" -> 70;
            default -> 90;
        };
        Long assignedTo = "INVESTIGATING".equals(status) ? EMPLOYEE : null;
        String reference = UUID.randomUUID().toString();
        jdbcTemplate.update("""
                INSERT INTO fraud_alerts (reference, user_id, account_id, transfer_reference, triggered_rules,
                    risk_score, severity, decision, status, assigned_to, created_at, updated_at)
                VALUES (?, ?, ?, ?, JSON_ARRAY('HIGH_AMOUNT', 'NEW_DESTINATION'), ?, ?, ?, ?, ?, ?, ?)
                """, reference, userId, userId + 500_000, UUID.randomUUID().toString(),
                score, severity, decision, status, assignedTo, Timestamp.from(createdAt), Timestamp.from(createdAt));
        // By reference, not LAST_INSERT_ID(): that is per connection, and the pool may give us another.
        return jdbcTemplate.queryForObject("SELECT id FROM fraud_alerts WHERE reference = ?", Long.class, reference);
    }

    private String transferRef(long id) {
        return jdbcTemplate.queryForObject("SELECT transfer_reference FROM fraud_alerts WHERE id = ?", String.class, id);
    }

    private long accountId(long id) {
        return jdbcTemplate.queryForObject("SELECT account_id FROM fraud_alerts WHERE id = ?", Long.class, id);
    }

    private List<Map<String, Object>> events(long alertId, String type) {
        return jdbcTemplate.queryForList("""
                SELECT aggregate_version, payload FROM outbox_events
                WHERE event_type = ? AND aggregate_type = 'fraud-alert' AND aggregate_id = ?
                """, type, String.valueOf(alertId));
    }

    private Map<String, Object> singleEvent(long alertId, String type) {
        List<Map<String, Object>> events = events(alertId, type);
        assertThat(events).hasSize(1);
        return events.get(0);
    }
}

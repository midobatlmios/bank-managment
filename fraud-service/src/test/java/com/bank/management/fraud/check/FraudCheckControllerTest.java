package com.bank.management.fraud.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.web.security.ServiceKeyFilter;
import com.bank.management.common.web.security.ServiceKeyProperties;
import com.bank.management.fraud.test.TestClock;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 5.3: {@code POST /internal/fraud/check} end to end, with real commits: the answer, the
 * {@code check_requests} row, the alert and the outbox event (DESIGN §9).
 *
 * <p>The clock is pinned to June 2026: 14:00 in Casablanca for daytime checks, 00:30 for the night
 * one. Each test uses its own accounts, so one test's checks never count in another's VELOCITY.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FraudCheckControllerTest {
    private static final Logger log = LoggerFactory.getLogger(FraudCheckControllerTest.class);
    private static final String URL = "/internal/fraud/check";
    private static final String LEDGER = "ledger-service";
    private static final Instant DAYTIME = Instant.parse("2026-06-15T13:00:00Z");
    /** 00:30 in Casablanca (UTC+1 in June). */
    private static final Instant NIGHT = Instant.parse("2026-06-15T23:30:00Z");
    private static final AtomicLong ACCOUNTS = new AtomicLong(10_000);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ServiceKeyProperties serviceKeys;

    @Autowired
    private TestClock clock;

    private long from;
    private long to;

    @BeforeEach
    void freshAccountsAtDaytime() {
        from = ACCOUNTS.incrementAndGet();
        to = ACCOUNTS.incrementAndGet();
        clock.pinAt(DAYTIME);
    }

    // ---------------------------------------------------------------- the three answers

    @Test
    void smallTransferIsAllowedWithoutAlert() throws Exception {
        String reference = reference();

        check(reference, "150.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("ALLOW"))
                .andExpect(jsonPath("$.score").value(0))
                .andExpect(jsonPath("$.triggeredRules").isEmpty());

        Map<String, Object> row = checkRow(reference);
        assertThat(row.get("decision")).isEqualTo("ALLOW");
        // Stamped with the pinned clock, stored as UTC (DESIGN §17).
        assertThat(jdbcTemplate.queryForObject(
                "SELECT created_at FROM check_requests WHERE transfer_reference = ?", Timestamp.class, reference)
                .toInstant()).isEqualTo(DAYTIME);
        assertThat(alertCount(reference)).isZero();
    }

    /** The §9 example: HIGH_AMOUNT 40 + NEW_DESTINATION 30 = 70 → REVIEW, alert HIGH, no event. */
    @Test
    void highAmountToSomeoneNewIsReviewedWithAHighAlert() throws Exception {
        String reference = reference();

        check(reference, "25000.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("REVIEW"))
                .andExpect(jsonPath("$.score").value(70))
                .andExpect(jsonPath("$.triggeredRules[0]").value("HIGH_AMOUNT"))
                .andExpect(jsonPath("$.triggeredRules[1]").value("NEW_DESTINATION"));

        Map<String, Object> alert = alert(reference);
        assertThat(alert.get("severity")).isEqualTo("HIGH");
        assertThat(alert.get("decision")).isEqualTo("REVIEW");
        assertThat(alert.get("status")).isEqualTo("OPEN");
        assertThat(((Number) alert.get("risk_score")).intValue()).isEqualTo(70);
        assertThat(((Number) alert.get("user_id")).longValue()).isEqualTo(7L);
        assertThat(((Number) alert.get("account_id")).longValue()).isEqualTo(from);
        assertThat(objectMapper.readTree((String) alert.get("triggered_rules")).toString())
                .isEqualTo("[\"HIGH_AMOUNT\",\"NEW_DESTINATION\"]");
        // Only CRITICAL alerts freeze the account: a HIGH one just holds the transfer.
        assertThat(raisedEvents(alert)).isEmpty();
    }

    /** VELOCITY alone is 50: the lowest REVIEW, MEDIUM. Its data is the endpoint's own rows. */
    @Test
    void sixthCheckInTenMinutesIsAMediumReview() throws Exception {
        for (int i = 0; i < 5; i++) {
            check(reference(), "100.00").andExpect(jsonPath("$.decision").value("ALLOW"));
        }
        String sixth = reference();

        check(sixth, "100.00")
                .andExpect(jsonPath("$.decision").value("REVIEW"))
                .andExpect(jsonPath("$.score").value(50))
                .andExpect(jsonPath("$.triggeredRules[0]").value("VELOCITY"));
        assertThat(alert(sixth).get("severity")).isEqualTo("MEDIUM");
    }

    /**
     * At 00:30 in Casablanca: HIGH_AMOUNT 40 + NEW_DESTINATION 30 + NIGHT_ACTIVITY 20 = 90 → BLOCK,
     * CRITICAL alert, and {@code fraud.alert.raised} in the outbox for the ledger to freeze the account.
     */
    @Test
    void largeNightTransferToSomeoneNewIsBlockedAndRaised() throws Exception {
        clock.pinAt(NIGHT);
        String reference = reference();

        check(reference, "25000.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("BLOCK"))
                .andExpect(jsonPath("$.score").value(90))
                .andExpect(jsonPath("$.triggeredRules.length()").value(3));

        Map<String, Object> alert = alert(reference);
        assertThat(alert.get("severity")).isEqualTo("CRITICAL");
        assertThat(alert.get("decision")).isEqualTo("BLOCK");

        List<Map<String, Object>> events = raisedEvents(alert);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("status")).isEqualTo("PENDING");
        JsonNode envelope = objectMapper.readTree((String) events.get(0).get("payload"));
        assertThat(envelope.get("producer").asString()).isEqualTo("fraud-service");
        assertThat(envelope.get("aggregateId").asString()).isEqualTo("fraud-alert:" + alert.get("id"));
        JsonNode payload = envelope.get("payload");
        assertThat(payload.get("alertId").asLong()).isEqualTo(((Number) alert.get("id")).longValue());
        assertThat(payload.get("userId").asLong()).isEqualTo(7L);
        assertThat(payload.get("accountId").asLong()).isEqualTo(from);
        assertThat(payload.get("transferRef").asString()).isEqualTo(reference);
        assertThat(payload.get("severity").asString()).isEqualTo("CRITICAL");
    }

    // ---------------------------------------------------------------- asked twice

    /** The ledger's recheck job may ask again: same answer, nothing created twice (V3). */
    @Test
    void askingTwiceGivesTheFirstAnswerAndCreatesNothingNew() throws Exception {
        String reference = reference();
        check(reference, "25000.00").andExpect(jsonPath("$.score").value(70));

        // Later, at night, after more checks: a fresh score would differ. The stored one is returned.
        clock.pinAt(NIGHT);
        check(reference, "25000.00")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("REVIEW"))
                .andExpect(jsonPath("$.score").value(70))
                .andExpect(jsonPath("$.triggeredRules.length()").value(2));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM check_requests WHERE transfer_reference = ?", Integer.class, reference))
                .isEqualTo(1);
        assertThat(alertCount(reference)).isEqualTo(1);
    }

    @Test
    void sameReferenceWithOtherDetailsIs409() throws Exception {
        String reference = reference();
        check(reference, "150.00").andExpect(status().isOk());

        check(reference, "9000.00")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    // ---------------------------------------------------------------- who may call

    @Test
    void needsTheLedgersServiceKey() throws Exception {
        String body = body(reference(), "150.00");

        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body)
                        .header(ServiceKeyFilter.SERVICE_NAME_HEADER, LEDGER)
                        .header(ServiceKeyFilter.SERVICE_KEY_HEADER, "x".repeat(36)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body)
                        .header(ServiceKeyFilter.SERVICE_NAME_HEADER, "notification-service")
                        .header(ServiceKeyFilter.SERVICE_KEY_HEADER, ledgerKey()))
                .andExpect(status().isUnauthorized());
    }

    /** A user's token, even an admin's, never opens /internal/**. */
    @Test
    void anAccessTokenIsNotEnough() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body(reference(), "150.00"))
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void badBodyIs400AndSavesNothing() throws Exception {
        String reference = reference();
        String body = """
                {"transferReference": "%s", "userId": 7, "fromAccountId": %d, "toAccountId": %d, "amount": -5}
                """.formatted(reference, from, to);

        withKey(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(jdbcTemplate.queryForList(
                "SELECT id FROM check_requests WHERE transfer_reference = ?", reference)).isEmpty();
    }

    // ---------------------------------------------------------------- speed

    /**
     * DESIGN §9: the pre-check answers in under 300 ms (the ledger gives up at 800 ms). Measured here
     * without the network, after a warm-up: the median must be well under that.
     */
    @Test
    void answersWellUnder300Milliseconds() throws Exception {
        for (int i = 0; i < 5; i++) {
            freshAccountsAtDaytime();
            check(reference(), "25000.00").andExpect(status().isOk());
        }
        List<Long> millis = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            freshAccountsAtDaytime();
            long start = System.nanoTime();
            check(reference(), "25000.00").andExpect(status().isOk());
            millis.add((System.nanoTime() - start) / 1_000_000);
        }
        Collections.sort(millis);
        long median = millis.get(millis.size() / 2);
        log.info("Pre-check time over 20 calls: median {} ms, max {} ms", median, millis.get(millis.size() - 1));

        assertThat(median).isLessThan(100);
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions check(String reference, String amount) throws Exception {
        return withKey(body(reference, amount));
    }

    private ResultActions withKey(String body) throws Exception {
        return mockMvc.perform(post(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .header(ServiceKeyFilter.SERVICE_NAME_HEADER, LEDGER)
                .header(ServiceKeyFilter.SERVICE_KEY_HEADER, ledgerKey()));
    }

    private String body(String reference, String amount) {
        return """
                {"transferReference": "%s", "userId": 7, "fromAccountId": %d, "toAccountId": %d, "amount": %s}
                """.formatted(reference, from, to, amount);
    }

    private String ledgerKey() {
        return serviceKeys.callers().get(LEDGER).key();
    }

    private static String reference() {
        return UUID.randomUUID().toString();
    }

    private Map<String, Object> checkRow(String reference) {
        return jdbcTemplate.queryForMap(
                "SELECT decision, score FROM check_requests WHERE transfer_reference = ?", reference);
    }

    private Map<String, Object> alert(String reference) {
        return jdbcTemplate.queryForMap(
                """
                SELECT id, user_id, account_id, triggered_rules, risk_score, severity, decision, status
                FROM fraud_alerts WHERE transfer_reference = ?
                """,
                reference);
    }

    private int alertCount(String reference) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fraud_alerts WHERE transfer_reference = ?", Integer.class, reference);
    }

    private List<Map<String, Object>> raisedEvents(Map<String, Object> alert) {
        return jdbcTemplate.queryForList(
                """
                SELECT status, payload FROM outbox_events
                WHERE event_type = 'fraud.alert.raised' AND aggregate_type = 'fraud-alert' AND aggregate_id = ?
                """,
                String.valueOf(alert.get("id")));
    }
}

package com.bank.management.fraud.rule;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 5.2, with the database: the seeded rules as they are loaded from {@code fraud_rules}, and the
 * history read from {@code check_requests} and {@code transfer_outcomes}.
 *
 * <p>The engine is built here with a fixed {@link Clock} (14:00 in Casablanca, June 2026) instead of
 * the service's real one. Every test is rolled back.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class FraudRuleEngineTest {
    private static final Instant NOW = Instant.parse("2026-06-15T13:00:00Z");
    private static final long FROM = 101;
    private static final long TO = 202;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private FraudRules fraudRules;

    @Autowired
    private FraudHistory history;

    private FraudRuleCache cache;
    private FraudRuleEngine engine;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        cache = new FraudRuleCache(new JdbcFraudRuleLoader(jdbcTemplate, fraudRules), clock);
        engine = new FraudRuleEngine(cache, history, clock);
    }

    @Test
    void loadsTheFiveSeededRules() {
        assertThat(cache.rules()).extracting(FraudRule::code).containsExactly(
                "HIGH_AMOUNT", "VELOCITY", "NEW_DESTINATION", "NIGHT_ACTIVITY", "REPEATED_FAILURES");
    }

    @Test
    void smallDaytimeTransferIsAllowed() {
        RiskAssessment assessment = engine.assess(transfer("150.00"));

        assertThat(assessment.score()).isZero();
        assertThat(assessment.decision()).isEqualTo(Decision.ALLOW);
        assertThat(assessment.triggeredRules()).isEmpty();
    }

    /** 25,000 to someone never paid before: HIGH_AMOUNT 40 + NEW_DESTINATION 30 = 70. */
    @Test
    void highAmountToSomeoneNewIsReviewed() {
        RiskAssessment assessment = engine.assess(transfer("25000.00"));

        assertThat(assessment.triggeredRules()).containsExactly("HIGH_AMOUNT", "NEW_DESTINATION");
        assertThat(assessment.score()).isEqualTo(70);
        assertThat(assessment.decision()).isEqualTo(Decision.REVIEW);
        assertThat(assessment.severity()).isEqualTo(Severity.HIGH);
    }

    /** The same amount to someone already paid: only HIGH_AMOUNT, 40, allowed. */
    @Test
    void knownDestinationComesFromTransferOutcomes() {
        insertOutcome(FROM, TO, "COMPLETED", NOW.minus(Duration.ofDays(30)));
        insertOutcome(FROM, 999, "FAILED", NOW.minus(Duration.ofDays(1)));

        assertThat(history.hasCompletedTransfer(FROM, TO)).isTrue();
        assertThat(history.hasCompletedTransfer(TO, FROM)).isFalse();
        assertThat(history.hasCompletedTransfer(FROM, 999)).isFalse();
        assertThat(engine.assess(transfer("25000.00")).triggeredRules()).containsExactly("HIGH_AMOUNT");
    }

    /** VELOCITY counts this account's checks in the last 10 minutes, nobody else's. */
    @Test
    void velocityComesFromCheckRequests() {
        for (int minute = 1; minute <= 5; minute++) {
            insertCheck(FROM, NOW.minus(Duration.ofMinutes(minute)));
        }
        insertCheck(FROM, NOW.minus(Duration.ofMinutes(11)));
        insertCheck(FROM + 1, NOW.minus(Duration.ofMinutes(1)));

        assertThat(history.countChecksSince(FROM, NOW.minus(Duration.ofMinutes(10)))).isEqualTo(5);
        assertThat(engine.assess(transfer("150.00")).triggeredRules()).containsExactly("VELOCITY");
    }

    /** REPEATED_FAILURES counts FAILED and REJECTED in the last hour, not COMPLETED. */
    @Test
    void repeatedFailuresComeFromTransferOutcomes() {
        insertOutcome(FROM, TO, "FAILED", NOW.minus(Duration.ofMinutes(10)));
        insertOutcome(FROM, TO, "REJECTED", NOW.minus(Duration.ofMinutes(20)));
        insertOutcome(FROM, TO, "COMPLETED", NOW.minus(Duration.ofMinutes(25)));
        insertOutcome(FROM, TO, "FAILED", NOW.minus(Duration.ofMinutes(61)));
        assertThat(engine.assess(transfer("150.00")).triggeredRules()).isEmpty();

        insertOutcome(FROM, TO, "FAILED", NOW.minus(Duration.ofMinutes(30)));
        assertThat(history.countFailuresSince(FROM, NOW.minus(Duration.ofMinutes(60)))).isEqualTo(3);
        assertThat(engine.assess(transfer("150.00")).triggeredRules()).containsExactly("REPEATED_FAILURES");
    }

    /** A disabled rule is not loaded, and the cache shows it only after evict(). */
    @Test
    void disabledRuleIsLeftOutAfterEvict() {
        assertThat(engine.assess(transfer("25000.00")).score()).isEqualTo(70);

        jdbcTemplate.update("UPDATE fraud_rules SET enabled = FALSE WHERE code = 'HIGH_AMOUNT'");
        assertThat(engine.assess(transfer("25000.00")).score()).isEqualTo(70); // still the cached copy

        cache.evict();
        assertThat(engine.assess(transfer("25000.00")).triggeredRules()).containsExactly("NEW_DESTINATION");
    }

    /** A row broken by hand in SQL is skipped; the other rules keep working. */
    @Test
    void brokenRuleIsSkipped() {
        jdbcTemplate.update("UPDATE fraud_rules SET parameters = '{\"minAmount\": \"lots\"}' WHERE code = 'HIGH_AMOUNT'");

        assertThat(cache.rules()).extracting(FraudRule::code)
                .containsExactly("VELOCITY", "NEW_DESTINATION", "NIGHT_ACTIVITY", "REPEATED_FAILURES");
    }

    private static TransferCheck transfer(String amount) {
        return new TransferCheck(UUID.randomUUID().toString(), 7, FROM, TO, new BigDecimal(amount));
    }

    private void insertCheck(long fromAccountId, Instant at) {
        jdbcTemplate.update(
                """
                INSERT INTO check_requests (transfer_reference, user_id, from_account_id, to_account_id,
                                            amount, decision, score, created_at)
                VALUES (?, 7, ?, ?, 100.00, 'ALLOW', 0, ?)
                """,
                UUID.randomUUID().toString(), fromAccountId, TO, Timestamp.from(at));
    }

    private void insertOutcome(long from, long to, String status, Instant at) {
        jdbcTemplate.update(
                """
                INSERT INTO transfer_outcomes (transfer_reference, from_account_id, to_account_id, amount,
                                               status, occurred_at)
                VALUES (?, ?, ?, 100.00, ?, ?)
                """,
                UUID.randomUUID().toString(), from, to, status, Timestamp.from(at));
    }
}

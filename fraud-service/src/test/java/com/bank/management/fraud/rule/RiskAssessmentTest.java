package com.bank.management.fraud.rule;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.RiskAssessment.Severity;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Task 5.2: the score table of DESIGN §9, at each boundary. */
class RiskAssessmentTest {

    private static List<FraudRule> weights(int... weights) {
        return Arrays.stream(weights)
                .mapToObj(weight -> (FraudRule) new HighAmountRule("R" + weight, weight, BigDecimal.ONE))
                .toList();
    }

    @ParameterizedTest(name = "score {0} → {1} {2}")
    @CsvSource({
            "0, ALLOW,",
            "49, ALLOW,",
            "50, REVIEW, MEDIUM",
            "64, REVIEW, MEDIUM",
            "65, REVIEW, HIGH",
            "79, REVIEW, HIGH",
            "80, BLOCK, CRITICAL",
            "100, BLOCK, CRITICAL"})
    void decisionAndSeverityFollowTheScore(int score, Decision decision, Severity severity) {
        RiskAssessment assessment = RiskAssessment.of(score == 0 ? List.of() : weights(score));

        assertThat(assessment.score()).isEqualTo(score);
        assertThat(assessment.decision()).isEqualTo(decision);
        assertThat(assessment.severity()).isEqualTo(severity);
    }

    /** The example the pre-check tests use (task 5.3): HIGH_AMOUNT 40 + NEW_DESTINATION 30 = 70. */
    @Test
    void highAmountToSomeoneNewIsAHighReview() {
        RiskAssessment assessment = RiskAssessment.of(List.of(
                new HighAmountRule("HIGH_AMOUNT", 40, new BigDecimal("20000.00")),
                new NewDestinationRule("NEW_DESTINATION", 30, new BigDecimal("3000.00"))));

        assertThat(assessment.score()).isEqualTo(70);
        assertThat(assessment.decision()).isEqualTo(Decision.REVIEW);
        assertThat(assessment.severity()).isEqualTo(Severity.HIGH);
        assertThat(assessment.triggeredRules()).containsExactly("HIGH_AMOUNT", "NEW_DESTINATION");
    }

    /** All five seeded rules add up to 170: the score stops at 100. */
    @Test
    void scoreIsCappedAt100() {
        RiskAssessment assessment = RiskAssessment.of(weights(40, 50, 30, 20, 30));

        assertThat(assessment.score()).isEqualTo(100);
        assertThat(assessment.decision()).isEqualTo(Decision.BLOCK);
        assertThat(assessment.triggeredRules()).hasSize(5);
    }
}

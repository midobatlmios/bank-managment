package com.bank.management.fraud.rule;

import java.util.List;

/**
 * The answer for one transfer (DESIGN §9): which rules fired, the score, and what it means.
 *
 * <pre>
 * score = sum of the weights of the rules that fired, at most 100
 *   &lt; 50  → ALLOW   (no alert)
 *  50–64 → REVIEW  MEDIUM
 *  65–79 → REVIEW  HIGH
 *   ≥ 80 → BLOCK   CRITICAL
 * </pre>
 *
 * @param severity {@code null} for ALLOW: no alert is created
 */
public record RiskAssessment(int score, Decision decision, Severity severity, List<String> triggeredRules) {
    public static final int MAX_SCORE = 100;
    static final int REVIEW_FROM = 50;
    static final int HIGH_FROM = 65;
    static final int BLOCK_FROM = 80;

    public enum Decision { ALLOW, REVIEW, BLOCK }

    public enum Severity { MEDIUM, HIGH, CRITICAL }

    public RiskAssessment {
        triggeredRules = List.copyOf(triggeredRules);
    }

    /** Builds the assessment from the rules that fired. */
    public static RiskAssessment of(List<FraudRule> triggered) {
        int sum = triggered.stream().mapToInt(FraudRule::weight).sum();
        int score = Math.min(sum, MAX_SCORE);
        List<String> codes = triggered.stream().map(FraudRule::code).toList();
        if (score >= BLOCK_FROM) {
            return new RiskAssessment(score, Decision.BLOCK, Severity.CRITICAL, codes);
        }
        if (score >= HIGH_FROM) {
            return new RiskAssessment(score, Decision.REVIEW, Severity.HIGH, codes);
        }
        if (score >= REVIEW_FROM) {
            return new RiskAssessment(score, Decision.REVIEW, Severity.MEDIUM, codes);
        }
        return new RiskAssessment(score, Decision.ALLOW, null, codes);
    }
}

package com.bank.management.fraud.check;

import com.bank.management.fraud.rule.RiskAssessment;
import com.bank.management.fraud.rule.RiskAssessment.Decision;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** The {@code check_requests} table: every pre-check and the answer it got (DESIGN §9). */
@Repository
class CheckRequests {
    private static final TypeReference<List<String>> CODES = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    CheckRequests(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** A check already answered for this transfer, with what it was asked. */
    record Stored(long userId, long fromAccountId, long toAccountId, BigDecimal amount, FraudCheckResponse answer) {

        boolean sameTransfer(FraudCheckRequest request) {
            return userId == request.userId()
                    && fromAccountId == request.fromAccountId()
                    && toAccountId == request.toAccountId()
                    && amount.compareTo(request.amount()) == 0;
        }
    }

    Optional<Stored> find(String transferReference) {
        return jdbcTemplate.query(
                """
                SELECT user_id, from_account_id, to_account_id, amount, decision, score, triggered_rules
                FROM check_requests WHERE transfer_reference = ?
                """,
                (row, number) -> new Stored(
                        row.getLong("user_id"),
                        row.getLong("from_account_id"),
                        row.getLong("to_account_id"),
                        row.getBigDecimal("amount"),
                        new FraudCheckResponse(
                                Decision.valueOf(row.getString("decision")),
                                row.getInt("score"),
                                objectMapper.readValue(row.getString("triggered_rules"), CODES))),
                transferReference).stream().findFirst();
    }

    /**
     * Saves the check. Must run in the caller's transaction, with the alert. A second row for the same
     * transfer fails on {@code uk_check_requests_transfer} (DuplicateKeyException).
     */
    void insert(FraudCheckRequest request, RiskAssessment assessment, Instant now) {
        jdbcTemplate.update(
                """
                INSERT INTO check_requests (transfer_reference, user_id, from_account_id, to_account_id, amount,
                                            decision, score, triggered_rules, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                request.transferReference(),
                request.userId(),
                request.fromAccountId(),
                request.toAccountId(),
                request.amount(),
                assessment.decision().name(),
                assessment.score(),
                objectMapper.writeValueAsString(assessment.triggeredRules()),
                Timestamp.from(now));
    }
}

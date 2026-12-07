package com.bank.management.auth.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.common.web.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Task 3.1: AuditService and OutboxService from common-web work unchanged on auth_db's own
 * tables, and they commit or roll back together with the business transaction (§5.4, §5.7).
 * These tests really commit (no @Transactional): a rollback is only visible after a real one.
 */
@SpringBootTest
@ActiveProfiles("test")
class SharedInfrastructureTest {
    @Autowired
    private AuditService auditService;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void auditAndOutboxCommitTogether() {
        UUID eventId = UUID.randomUUID();
        String targetId = eventId.toString();
        actAs(new CurrentUser(1, Set.of("ADMIN")));

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            auditService.record("KYC_DECISION", "USER", targetId, Map.of("decision", "VERIFIED"));
            outboxService.add(event(eventId));
        });

        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE target_id = ?", targetId)).isOne();
        Map<String, Object> outbox = jdbcTemplate.queryForMap(
                "SELECT aggregate_type, aggregate_id, event_type, status FROM outbox_events WHERE event_id = ?",
                targetId);
        assertThat(outbox)
                .containsEntry("aggregate_type", "user")
                .containsEntry("aggregate_id", "42")
                .containsEntry("event_type", "user.kyc-changed")
                .containsEntry("status", "PENDING");
    }

    @Test
    void auditAndOutboxRollBackWithAFailingBusinessTransaction() {
        UUID eventId = UUID.randomUUID();
        String targetId = eventId.toString();
        actAs(new CurrentUser(1, Set.of("ADMIN")));

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            auditService.record("KYC_DECISION", "USER", targetId, Map.of("decision", "VERIFIED"));
            outboxService.add(event(eventId));
            throw new IllegalStateException("Simulated business failure");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(count("SELECT COUNT(*) FROM audit_log WHERE target_id = ?", targetId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE event_id = ?", targetId)).isZero();
    }

    private void actAs(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }

    private int count(String sql, String arg) {
        return jdbcTemplate.queryForObject(sql, Integer.class, arg);
    }

    private EventEnvelope<Map<String, Object>> event(UUID eventId) {
        return new EventEnvelope<>(
                eventId, "user.kyc-changed", 1, Instant.now(), "auth-service", "user:42", 2,
                Map.of("kycStatus", "VERIFIED"));
    }
}

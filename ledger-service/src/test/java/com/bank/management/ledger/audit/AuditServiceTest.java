package com.bank.management.ledger.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.security.CurrentUser;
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
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class AuditServiceTest {
    @Autowired
    private AuditService auditService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsCurrentUserAndDetails() {
        String targetId = UUID.randomUUID().toString();
        setCurrentUser(new CurrentUser(7, Set.of("EMPLOYEE")));

        auditService.record(
                "ACCOUNT_FREEZE",
                "ACCOUNT",
                targetId,
                Map.of("reason", "review"));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                """
                SELECT actor_id, actor_role, action, target_type, target_id, details
                FROM audit_log
                WHERE target_id = ?
                """,
                targetId);
        assertEquals(7L, ((Number) row.get("actor_id")).longValue());
        assertEquals("EMPLOYEE", row.get("actor_role"));
        assertEquals("ACCOUNT_FREEZE", row.get("action"));
        assertEquals("ACCOUNT", row.get("target_type"));
        assertEquals(targetId, row.get("target_id"));
        String details = row.get("details").toString();
        assertTrue(details.contains("\"reason\""));
        assertTrue(details.contains("\"review\""));
    }

    @Test
    void auditRowRollsBackWithFailingBusinessTransaction() {
        String targetId = UUID.randomUUID().toString();
        setCurrentUser(new CurrentUser(7, Set.of("EMPLOYEE")));
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            auditService.record(
                    "ACCOUNT_FREEZE",
                    "ACCOUNT",
                    targetId,
                    Map.of("reason", "review"));
            throw new IllegalStateException("Simulated business failure");
        }));

        Integer rowCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE target_id = ?",
                Integer.class,
                targetId);
        assertEquals(0, rowCount);
    }

    @Test
    void requiresAnAuthenticatedCurrentUser() {
        SecurityContextHolder.clearContext();

        assertThrows(
                IllegalStateException.class,
                () -> auditService.record("ACTION", "TARGET", "1", Map.of()));
    }

    private void setCurrentUser(CurrentUser currentUser) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                currentUser,
                null,
                List.of()));
        SecurityContextHolder.setContext(context);
    }
}

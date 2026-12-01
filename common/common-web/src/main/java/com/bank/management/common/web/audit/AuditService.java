package com.bank.management.common.web.audit;

import com.bank.management.common.web.security.CurrentUser;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

@Service
public class AuditService {
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    /**
     * The Clock is optional: a service that defines a {@code Clock} bean (ledger-service, so
     * tests can pin the time) gets audit rows stamped with it; any other service gets UTC.
     */
    public AuditService(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, ObjectProvider<Clock> clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    public void record(
            String action,
            String targetType,
            String targetId,
            Map<String, ?> details) {
        validateText(action, "action", 100);
        validateText(targetType, "targetType", 100);
        validateText(targetId, "targetId", 100);

        CurrentUser currentUser = currentUser();
        String actorRole = currentUser.roles().stream()
                .sorted()
                .collect(Collectors.joining(","));
        if (actorRole.isEmpty()) {
            actorRole = null;
        } else if (actorRole.length() > 30) {
            throw new IllegalArgumentException("current user roles exceed audit_log.actor_role length");
        }

        String serializedDetails = details == null
                ? null
                : objectMapper.writeValueAsString(details);
        jdbcTemplate.update(
                """
                INSERT INTO audit_log (
                    actor_id, actor_role, action, target_type, target_id, details, ip, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                currentUser.userId(),
                actorRole,
                action,
                targetType,
                targetId,
                serializedDetails,
                requestIp(),
                Timestamp.from(Instant.now(clock)));
    }

    private CurrentUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CurrentUser currentUser)) {
            throw new IllegalStateException("An authenticated CurrentUser is required to record an audit entry");
        }
        return currentUser;
    }

    private String requestIp() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            return servletAttributes.getRequest().getRemoteAddr();
        }
        return null;
    }

    private void validateText(String value, String field, int maxLength) {
        Objects.requireNonNull(value, field);
        if (value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException(
                    field + " must be non-blank and at most " + maxLength + " characters");
        }
    }
}

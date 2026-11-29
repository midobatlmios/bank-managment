package com.bank.management.ledger.security;

import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.web.error.ApiErrorResponse;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes the standard error body (DESIGN §12) for 401 responses.
 *
 * <p>Why not {@code response.sendError(401)}: that forwards to Spring Boot's /error page,
 * which has a different JSON shape (or, behind security, an empty body). A 401 happens in a
 * filter, before any controller runs, so {@code GlobalExceptionHandler} never sees it.
 */
public class LedgerAuthenticationEntryPoint implements AuthenticationEntryPoint {
    private final ObjectMapper objectMapper;

    public LedgerAuthenticationEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException) throws IOException {
        String correlationId = correlationId(request);
        ApiErrorResponse body = new ApiErrorResponse(
                ErrorCode.UNAUTHORIZED.name(),
                "Authentication is required",
                Instant.now(),
                request.getRequestURI(),
                correlationId,
                List.of());
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(CorrelationIdFilter.HEADER_NAME, correlationId);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private static String correlationId(HttpServletRequest request) {
        Object attribute = request.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME);
        if (attribute instanceof String correlationId) {
            return correlationId;
        }
        return UUID.randomUUID().toString();
    }
}

package com.bank.management.common.web.security;

import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.ApiErrorResponse;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import tools.jackson.databind.ObjectMapper;

/**
 * The 401 and 403 answers written by Spring Security, in the standard error body (DESIGN §12).
 *
 * <p>Why this is needed: these errors happen in security filters, before any controller runs, so
 * {@code GlobalExceptionHandler} never sees them. Spring's defaults answer with an empty body
 * (or Boot's /error page), a different shape from every other error the client gets.
 *
 * <p>401 {@code TOKEN_EXPIRED} when the token is only expired, so a client knows a refresh will
 * fix it; 401 {@code UNAUTHORIZED} for a missing or invalid token; 403 {@code FORBIDDEN} for a
 * valid token without the needed role.
 */
public final class SecurityErrorResponses {
    private static final Logger log = LoggerFactory.getLogger(SecurityErrorResponses.class);

    private SecurityErrorResponses() {
    }

    public static AuthenticationEntryPoint authenticationEntryPoint(ObjectMapper objectMapper) {
        return (request, response, exception) -> {
            boolean expired = isExpired(exception);
            write(objectMapper, request, response, HttpServletResponse.SC_UNAUTHORIZED,
                    expired ? ErrorCode.TOKEN_EXPIRED : ErrorCode.UNAUTHORIZED,
                    expired ? "The access token has expired" : "Authentication is required");
        };
    }

    public static AccessDeniedHandler accessDeniedHandler(ObjectMapper objectMapper) {
        return (request, response, exception) -> write(objectMapper, request, response,
                HttpServletResponse.SC_FORBIDDEN, ErrorCode.FORBIDDEN,
                "You do not have permission to perform this action");
    }

    /**
     * For services that download the public key from auth-service: 503 when that fails, because the
     * token may be fine and we just can't check it. Any other failure is a normal 401.
     */
    public static AuthenticationFailureHandler authenticationFailureHandler(ObjectMapper objectMapper) {
        AuthenticationEntryPoint unauthorized = authenticationEntryPoint(objectMapper);
        return (request, response, exception) -> {
            if (exception instanceof AuthenticationServiceException) {
                log.error("Access tokens can't be checked: {}", exception.getMessage());
                write(objectMapper, request, response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                        ErrorCode.SERVICE_UNAVAILABLE, "The service is temporarily unavailable");
            } else {
                unauthorized.commence(request, response, exception);
            }
        };
    }

    /** Spring's JWT validator reports an expired token with a message starting "Jwt expired at". */
    static boolean isExpired(AuthenticationException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains("Jwt expired")) {
                return true;
            }
        }
        return false;
    }

    private static void write(
            ObjectMapper objectMapper,
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            ErrorCode code,
            String message) throws IOException {
        String correlationId = correlationId(request);
        ApiErrorResponse body = new ApiErrorResponse(
                code.name(), message, Instant.now(), request.getRequestURI(), correlationId, List.of());
        response.setStatus(status);
        response.setHeader(CorrelationIdFilter.HEADER_NAME, correlationId);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    private static String correlationId(HttpServletRequest request) {
        Object attribute = request.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME);
        return attribute instanceof String correlationId ? correlationId : UUID.randomUUID().toString();
    }
}

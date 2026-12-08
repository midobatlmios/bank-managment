package com.bank.management.ledger.security;

import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.ApiErrorResponse;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Why @Order: Spring asks each @RestControllerAdvice in turn, and the first one with any
 * matching handler wins. GlobalExceptionHandler has a catch-all {@code Exception} handler, so
 * if it were asked first, a denied @PreAuthorize would become a 500. Without @Order the
 * sequence is not guaranteed; with it, this advice is always asked first.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LedgerSecurityExceptionHandler {
    @ExceptionHandler(AuthorizationDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAuthorizationDenied(
            AuthorizationDeniedException exception,
            HttpServletRequest request) {
        String correlationId = correlationId(request);
        ApiErrorResponse body = new ApiErrorResponse(
                ErrorCode.FORBIDDEN.name(),
                "You do not have permission to perform this action",
                Instant.now(),
                request.getRequestURI(),
                correlationId,
                List.of());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .header(CorrelationIdFilter.HEADER_NAME, correlationId)
                .body(body);
    }

    private String correlationId(HttpServletRequest request) {
        Object attribute = request.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME);
        if (attribute instanceof String correlationId) {
            return correlationId;
        }
        return UUID.randomUUID().toString();
    }
}

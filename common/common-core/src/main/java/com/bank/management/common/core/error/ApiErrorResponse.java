package com.bank.management.common.core.error;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record ApiErrorResponse(
        String code,
        String message,
        Instant timestamp,
        String path,
        String correlationId,
        List<ApiFieldError> errors) {

    public ApiErrorResponse {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(correlationId, "correlationId");
        errors = List.copyOf(errors);
    }
}

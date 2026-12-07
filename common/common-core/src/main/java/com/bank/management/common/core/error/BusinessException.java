package com.bank.management.common.core.error;

import java.util.Objects;

public class BusinessException extends RuntimeException {
    private final ErrorCode errorCode;
    private final String field;

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, null, message);
    }

    /**
     * An error about one request field (a duplicate email, a wrong current password). The error
     * body then lists it in {@code errors[]}, so the client can show it next to that input.
     */
    protected BusinessException(ErrorCode errorCode, String field, String message) {
        super(message);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.field = field;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /** The request field this error is about, or null. */
    public String getField() {
        return field;
    }
}

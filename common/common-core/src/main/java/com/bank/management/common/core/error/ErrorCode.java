package com.bank.management.common.core.error;

public enum ErrorCode {
    VALIDATION_FAILED(400),
    SAME_ACCOUNT(400),
    CURRENCY_MISMATCH(400),
    UNAUTHORIZED(401),
    INVALID_CREDENTIALS(401),
    TOKEN_EXPIRED(401),
    FORBIDDEN(403),
    ACCOUNT_LOCKED(403),
    KYC_NOT_VERIFIED(403),
    NOT_FOUND(404),
    METHOD_NOT_ALLOWED(405),
    CONFLICT(409),
    IDEMPOTENCY_KEY_REUSED(409),
    ALREADY_REVERSED(409),
    INVALID_STATE(409),
    DUPLICATE(409),
    /** An optimistic transfer lost every try against other transfers on the same account (task 6.7.3). */
    ACCOUNT_BUSY(409),
    UNSUPPORTED_MEDIA_TYPE(415),
    INSUFFICIENT_FUNDS(422),
    DAILY_LIMIT_EXCEEDED(422),
    PER_TRANSFER_LIMIT_EXCEEDED(422),
    ACCOUNT_FROZEN(422),
    ACCOUNT_CLOSED(422),
    TRANSFER_REJECTED(422),
    RATE_LIMITED(429),
    INTERNAL_ERROR(500),
    SERVICE_UNAVAILABLE(503);

    private final int httpStatus;

    ErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}

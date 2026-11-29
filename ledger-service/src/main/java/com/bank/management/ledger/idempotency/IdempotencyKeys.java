package com.bank.management.ledger.idempotency;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;

/** The one rule for the {@code Idempotency-Key} header (DESIGN §8.3): 8–64 characters. */
public final class IdempotencyKeys {
    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 64;

    private IdempotencyKeys() {
    }

    /** Throws 400 VALIDATION_FAILED. A 400 is never stored, so the client can fix it and retry (§5.1). */
    public static void requireValid(String idempotencyKey) {
        if (idempotencyKey == null
                || idempotencyKey.isBlank()
                || idempotencyKey.length() < MIN_LENGTH
                || idempotencyKey.length() > MAX_LENGTH) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key must be between " + MIN_LENGTH + " and " + MAX_LENGTH + " characters");
        }
    }
}

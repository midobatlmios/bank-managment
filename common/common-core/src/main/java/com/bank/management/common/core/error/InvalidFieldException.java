package com.bank.management.common.core.error;

import java.util.Objects;

/**
 * 400 {@code VALIDATION_FAILED} for a rule that bean validation can't check by itself, because it
 * needs the database: "the current password is wrong", "the new password is the same as the old
 * one". Same body as any other validation error, with the field named.
 */
public class InvalidFieldException extends BusinessException {

    public InvalidFieldException(String field, String message) {
        super(ErrorCode.VALIDATION_FAILED, Objects.requireNonNull(field, "field"), message);
    }
}

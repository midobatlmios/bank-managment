package com.bank.management.common.core.error;

import java.util.Objects;

/**
 * 409 {@code DUPLICATE}: the value must be unique and is already taken (an email at signup, for
 * example). It names the field, so the error body can point at the right input, like a 400 does.
 */
public final class DuplicateException extends BusinessException {

    public DuplicateException(String field, String message) {
        super(ErrorCode.DUPLICATE, Objects.requireNonNull(field, "field"), message);
    }
}

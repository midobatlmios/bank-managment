package com.bank.management.common.core.error;

public final class ValidationException extends BusinessException {
    public ValidationException(String message) {
        super(ErrorCode.VALIDATION_FAILED, message);
    }
}

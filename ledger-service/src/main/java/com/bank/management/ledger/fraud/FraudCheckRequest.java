package com.bank.management.ledger.fraud;

import java.math.BigDecimal;
import java.util.Objects;

public record FraudCheckRequest(
        String transferReference,
        long userId,
        long fromAccountId,
        long toAccountId,
        BigDecimal amount) {
    public FraudCheckRequest {
        Objects.requireNonNull(transferReference, "transferReference");
        Objects.requireNonNull(amount, "amount");
    }
}

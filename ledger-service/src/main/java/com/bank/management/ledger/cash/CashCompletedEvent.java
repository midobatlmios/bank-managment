package com.bank.management.ledger.cash;

import java.math.BigDecimal;

public record CashCompletedEvent(
        String operationRef,
        long accountId,
        long userId,
        CashOperationType type,
        BigDecimal amount,
        String currency) {
}

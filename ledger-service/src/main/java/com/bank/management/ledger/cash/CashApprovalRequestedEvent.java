package com.bank.management.ledger.cash;

import java.math.BigDecimal;

/**
 * {@code cash.approval-requested} (DESIGN §11): an operation of 50,000 or more is waiting for a
 * second person (four-eyes rule). {@code userId} is the account's owner, {@code requestedBy} the
 * employee who entered it: notification-service tells every other employee.
 */
public record CashApprovalRequestedEvent(
        String operationRef,
        long accountId,
        long userId,
        long requestedBy,
        CashOperationType type,
        BigDecimal amount,
        String currency) {
}

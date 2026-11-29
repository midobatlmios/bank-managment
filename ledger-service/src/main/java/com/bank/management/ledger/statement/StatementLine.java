package com.bank.management.ledger.statement;

import com.bank.management.ledger.journal.PostingDirection;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * One line of a statement: one posting on this account.
 *
 * <p>{@code reference} is the reference the customer already knows: for a transfer or a
 * cash operation it is that operation's reference (the UUID they got back when they made it);
 * for entries the bank makes itself (fee, interest, reversal) it is the journal entry's own.
 */
public record StatementLine(
        long postingId,
        Instant createdAt,
        String entryType,
        PostingDirection direction,
        BigDecimal amount,
        BigDecimal balanceAfter,
        String currency,
        String description,
        String reference) {
}

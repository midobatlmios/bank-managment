package com.bank.management.ledger.transfer;

import java.math.BigDecimal;

/**
 * The result of the read-only checks: everything the money transaction (task 1.21) needs.
 *
 * <p>It holds ids and values, never entities. The posting transaction must re-load the
 * accounts through the locking query (DESIGN §5.2), so passing entities across would
 * only invite using a stale balance or status.
 */
public record CheckedTransfer(
        long userId,
        long sourceAccountId,
        long destinationAccountId,
        long destinationOwnerUserId,
        String currency,
        BigDecimal amount,
        String description) {
}

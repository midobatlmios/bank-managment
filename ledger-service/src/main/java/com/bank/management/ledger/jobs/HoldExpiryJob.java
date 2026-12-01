package com.bank.management.ledger.jobs;

import com.bank.management.ledger.transfer.TransferRepository;
import com.bank.management.ledger.transfer.TransferTransactionService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * DESIGN §8.6: ON_HOLD transfers past {@code hold_expires_at} become EXPIRED.
 *
 * <p>The list is read first, then each transfer is expired in <b>its own</b> transaction, which
 * locks the row and checks it again ({@link TransferTransactionService#expireHold}). So a hold
 * the customer cancels at the same moment is never overwritten, and a second run (or a second
 * instance) finds nothing left to do: running it twice changes nothing more.
 */
@Component
public class HoldExpiryJob {
    static final int BATCH_SIZE = 500;

    private final TransferRepository transferRepository;
    private final TransferTransactionService transactionService;
    private final Clock clock;

    public HoldExpiryJob(
            TransferRepository transferRepository,
            TransferTransactionService transactionService,
            Clock clock) {
        this.transferRepository = transferRepository;
        this.transactionService = transactionService;
        this.clock = clock;
    }

    /** @return how many holds this run expired (at most {@value #BATCH_SIZE}; the next run continues). */
    public int run() {
        List<Long> ids = transferRepository.findExpiredHoldIds(Instant.now(clock), PageRequest.of(0, BATCH_SIZE));
        int expired = 0;
        for (long id : ids) {
            if (transactionService.expireHold(id)) {
                expired++;
            }
        }
        return expired;
    }
}

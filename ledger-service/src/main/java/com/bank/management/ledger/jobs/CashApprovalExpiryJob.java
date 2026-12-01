package com.bank.management.ledger.jobs;

import com.bank.management.ledger.cash.CashOperation;
import com.bank.management.ledger.cash.CashOperationRepository;
import com.bank.management.ledger.cash.CashOperationTransactionService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * DESIGN §8.3 / §8.6: a cash operation still PENDING_APPROVAL 24 h after it was created
 * becomes EXPIRED. No money ever moved for it, so there is nothing to undo.
 *
 * <p>Same shape as {@link HoldExpiryJob}: list, then one locked, re-checked row per transaction.
 */
@Component
public class CashApprovalExpiryJob {
    static final int BATCH_SIZE = 500;

    private final CashOperationRepository operationRepository;
    private final CashOperationTransactionService transactionService;
    private final Clock clock;

    public CashApprovalExpiryJob(
            CashOperationRepository operationRepository,
            CashOperationTransactionService transactionService,
            Clock clock) {
        this.operationRepository = operationRepository;
        this.transactionService = transactionService;
        this.clock = clock;
    }

    /** @return how many operations this run expired (at most {@value #BATCH_SIZE}). */
    public int run() {
        Instant createdBefore = Instant.now(clock).minus(CashOperation.APPROVAL_WINDOW);
        List<Long> ids = operationRepository.findPendingApprovalIdsCreatedBefore(
                createdBefore, PageRequest.of(0, BATCH_SIZE));
        int expired = 0;
        for (long id : ids) {
            if (transactionService.expirePendingApproval(id)) {
                expired++;
            }
        }
        return expired;
    }
}

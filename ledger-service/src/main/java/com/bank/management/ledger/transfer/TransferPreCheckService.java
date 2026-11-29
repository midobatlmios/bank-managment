package com.bank.management.ledger.transfer;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.ledger.account.AccountStatus;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * DESIGN §8.5 step 3: the checks that can run <em>before</em> any lock is taken.
 *
 * <p>Why a separate read-only transaction: the money transaction (task 1.21) must start
 * with the {@code SELECT ... FOR UPDATE} (§5.2). Doing these reads first, somewhere else,
 * keeps that rule and lets most bad requests fail without locking anything.
 *
 * <p>Nothing here is final. Status can change between this check and the lock, so 1.21
 * checks status again under the lock. Freezes and the daily limit are checked only there.
 */
@Service
public class TransferPreCheckService {
    private final LedgerAccountRepository accountRepository;

    public TransferPreCheckService(LedgerAccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @Transactional(readOnly = true)
    public CheckedTransfer check(long userId, TransferRequest request) {
        Objects.requireNonNull(request, "request");

        // Someone else's account gets the same 404 as a missing one (§6.4): no probing.
        LedgerAccount source = accountRepository.findCustomerAccountById(request.fromAccountId())
                .filter(account -> account.getOwnerUserId() == userId)
                .orElseThrow(() -> new NotFoundException("Source account not found"));
        if (source.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_CLOSED, "Source account is closed");
        }

        // A closed destination also gets 404, the same answer as the lookup (task 1.23).
        LedgerAccount destination = accountRepository
                .findCustomerAccountByAccountNumber(request.toAccountNumber())
                .filter(account -> account.getStatus() == AccountStatus.ACTIVE)
                .orElseThrow(() -> new NotFoundException("Destination account not found"));

        if (source.getId().equals(destination.getId())) {
            throw new BusinessException(
                    ErrorCode.SAME_ACCOUNT,
                    "Source and destination must be different accounts");
        }
        if (!source.getCurrency().equals(destination.getCurrency())) {
            throw new BusinessException(
                    ErrorCode.CURRENCY_MISMATCH,
                    "Source and destination accounts must use the same currency");
        }

        BigDecimal perTransferLimit = source.getPerTransferLimit();
        if (perTransferLimit != null && request.amount().compareTo(perTransferLimit) > 0) {
            throw new BusinessException(
                    ErrorCode.PER_TRANSFER_LIMIT_EXCEEDED,
                    "Amount exceeds the per-transfer limit of this account");
        }

        return new CheckedTransfer(
                userId,
                source.getId(),
                destination.getId(),
                destination.getOwnerUserId(),
                source.getCurrency(),
                request.amount(),
                request.description());
    }
}

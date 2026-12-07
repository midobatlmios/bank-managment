package com.bank.management.ledger.account;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.cash.CashOperationRepository;
import com.bank.management.ledger.cash.CashOperationStatus;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.ledger.security.CurrentUserProvider;
import com.bank.management.ledger.transfer.TransferRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Changing limits and closing (DESIGN §8.3, §8.4). Both start by locking the account row.
 *
 * <p>Why lock: PostingService reads the overdraft limit and the balance while holding this
 * same lock. Taking it first means a transfer that is posting right now finishes before we
 * look, so "balance is 0, close it" can never race with money still leaving the account.
 * {@code @Version} is a second safety net for any update that forgets to lock.
 */
@Service
public class AccountLifecycleService {
    private final LedgerAccountRepository accountRepository;
    private final AccountFreezeRepository freezeRepository;
    private final TransferRepository transferRepository;
    private final CashOperationRepository cashOperationRepository;
    private final OutboxService outboxService;
    private final AuditService auditService;
    private final CurrentUserProvider currentUserProvider;
    private final EntityManager entityManager;
    private final Clock clock;

    public AccountLifecycleService(
            LedgerAccountRepository accountRepository,
            AccountFreezeRepository freezeRepository,
            TransferRepository transferRepository,
            CashOperationRepository cashOperationRepository,
            OutboxService outboxService,
            AuditService auditService,
            CurrentUserProvider currentUserProvider,
            EntityManager entityManager,
            Clock clock) {
        this.clock = clock;
        this.accountRepository = accountRepository;
        this.freezeRepository = freezeRepository;
        this.transferRepository = transferRepository;
        this.cashOperationRepository = cashOperationRepository;
        this.outboxService = outboxService;
        this.auditService = auditService;
        this.currentUserProvider = currentUserProvider;
        this.entityManager = entityManager;
    }

    /** ADMIN only (checked in the controller). Audited with the old and new values. */
    @Transactional
    public AccountResponse changeLimits(long accountId, ChangeLimitsRequest request) {
        LedgerAccount account = lockCustomerAccount(accountId);
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "Limits of a closed account can't be changed");
        }

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("old", limits(account));
        account.changeLimits(
                request.dailyTransferLimit(),
                request.perTransferLimit(),
                request.overdraftLimit(),
                Instant.now(clock));
        details.put("new", limits(account));
        auditService.record("ACCOUNT_LIMITS_CHANGED", "ACCOUNT", Long.toString(accountId), details);

        return staffView(accountRepository.saveAndFlush(account));
    }

    /**
     * The owner or an employee (checked here and in the controller). A customer asking to close
     * someone else's account gets 404, as for any other account they don't own (§6.4).
     */
    @Transactional
    public AccountResponse close(long accountId) {
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        LedgerAccount account = lockCustomerAccount(accountId);
        boolean employee = currentUser.hasRole("EMPLOYEE");
        if (!employee && account.getOwnerUserId() != currentUser.userId()) {
            throw new NotFoundException("Account not found");
        }

        // §8.4 "Closing". Each refusal says why, so the customer knows what to do first.
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw refusal("The account is already closed");
        }
        if (account.getBalance().compareTo(BigDecimal.ZERO) != 0) {
            throw refusal("The balance must be exactly 0 before closing (move or pay in the difference)");
        }
        if (transferRepository.existsOnHoldTouching(accountId)) {
            throw refusal("A transfer to or from this account is on hold; wait for it or cancel it first");
        }
        if (cashOperationRepository.existsByAccountIdAndStatus(accountId, CashOperationStatus.PENDING_APPROVAL)) {
            throw refusal("A cash operation on this account is waiting for approval");
        }

        Instant now = Instant.now(clock);
        account.close(now);
        // Flush so @Version is bumped before we copy it into the event.
        LedgerAccount closed = accountRepository.saveAndFlush(account);
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                "account.closed",
                1,
                now,
                "ledger-service",
                "account:" + accountId,
                closed.getVersion(),
                new AccountClosedEvent(accountId, closed.getOwnerUserId())));
        auditService.record("ACCOUNT_CLOSED", "ACCOUNT", Long.toString(accountId), Map.of());

        return employee ? staffView(closed) : AccountResponse.from(closed, false, List.of());
    }

    private LedgerAccount lockCustomerAccount(long accountId) {
        List<LedgerAccount> locked = accountRepository.findCustomerAccountsByIdInForUpdate(List.of(accountId));
        if (locked.isEmpty()) {
            throw new NotFoundException("Account not found");
        }
        LedgerAccount account = locked.get(0);
        // §5.2 "no stale entities": use the row we just locked, not a cached copy.
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        return account;
    }

    private AccountResponse staffView(LedgerAccount account) {
        return AccountResponse.from(
                account,
                freezeRepository.existsByAccountIdAndReleasedAtIsNull(account.getId()),
                freezeRepository.findAllByAccountIdAndReleasedAtIsNullOrderByIdAsc(account.getId())
                        .stream()
                        .map(AccountFreezeResponse::from)
                        .toList());
    }

    private static Map<String, BigDecimal> limits(LedgerAccount account) {
        Map<String, BigDecimal> limits = new LinkedHashMap<>();
        limits.put("dailyTransferLimit", account.getDailyTransferLimit());
        limits.put("perTransferLimit", account.getPerTransferLimit());
        limits.put("overdraftLimit", account.getOverdraftLimit());
        return limits;
    }

    private static BusinessException refusal(String reason) {
        return new BusinessException(ErrorCode.INVALID_STATE, reason);
    }
}

package com.bank.management.ledger.account;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.common.web.outbox.OutboxService;
import com.bank.management.ledger.security.CurrentUserProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountFreezeService {
    private final AccountFreezeRepository freezeRepository;
    private final LedgerAccountRepository accountRepository;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final OutboxService outboxService;
    private final Clock clock;

    public AccountFreezeService(
            AccountFreezeRepository freezeRepository,
            LedgerAccountRepository accountRepository,
            CurrentUserProvider currentUserProvider,
            AuditService auditService,
            EntityManager entityManager,
            OutboxService outboxService,
            Clock clock) {
        this.clock = clock;
        this.freezeRepository = freezeRepository;
        this.accountRepository = accountRepository;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.outboxService = outboxService;
    }

    @Transactional
    public AccountFreezeResponse createManualFreeze(long accountId, String reason) {
        LedgerAccount account = lockCustomerAccount(accountId);
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        AccountFreeze freeze = freezeRepository.saveAndFlush(new AccountFreeze(
                account.getId(),
                FreezeType.MANUAL,
                reason,
                null,
                currentUser.userId(),
                Instant.now(clock)));
        auditService.record(
                "ACCOUNT_FREEZE_CREATED",
                "ACCOUNT",
                Long.toString(accountId),
                Map.of("freezeId", freeze.getId(), "type", freeze.getType(), "reason", reason));
        addFreezeEvent("account.frozen", 1, account, freeze, freeze.getCreatedAt());
        return AccountFreezeResponse.from(freeze);
    }

    @Transactional
    public AccountFreezeResponse release(long accountId, long freezeId, String note) {
        LedgerAccount account = lockCustomerAccount(accountId);
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        AccountFreeze freeze = freezeRepository.findByIdAndAccountIdForUpdate(freezeId, accountId)
                .orElseThrow(() -> new NotFoundException("Account freeze not found"));
        if (freeze.getReleasedAt() != null) {
            throw new BusinessException(ErrorCode.INVALID_STATE, "Account freeze has already been released");
        }
        if (!currentUser.hasRole("ADMIN") && freeze.getType() != FreezeType.MANUAL) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN,
                    "Employees may release manual freezes only");
        }

        Instant releasedAt = Instant.now(clock);
        freeze.release(currentUser.userId(), note, releasedAt);
        auditService.record(
                "ACCOUNT_FREEZE_RELEASED",
                "ACCOUNT",
                Long.toString(accountId),
                Map.of(
                        "freezeId", freeze.getId(),
                        "type", freeze.getType(),
                        "note", note == null ? "" : note));
        // "Unfrozen" must be true: with other active freezes the account still can't send money.
        // (Hibernate flushes the release before this query runs.)
        if (!freezeRepository.existsByAccountIdAndReleasedAtIsNull(accountId)) {
            addFreezeEvent("account.unfrozen", 2, account, freeze, releasedAt);
        }
        return AccountFreezeResponse.from(freeze);
    }

    /**
     * The aggregate is the freeze itself, not the account: an account can hold several freezes,
     * and its own @Version does not change when one is added. Version 1 = created, 2 = released.
     */
    private void addFreezeEvent(
            String eventType,
            long aggregateVersion,
            LedgerAccount account,
            AccountFreeze freeze,
            Instant occurredAt) {
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                eventType,
                1,
                occurredAt,
                "ledger-service",
                "account_freeze:" + freeze.getId(),
                aggregateVersion,
                new AccountFreezeEvent(account.getId(), account.getOwnerUserId(), freeze.getType())));
    }

    /**
     * §5.3: after a correction (reversal) the balance is below {@code -overdraftLimit}. Adds a
     * NEGATIVE_BALANCE freeze unless one is already active (at most one per account).
     *
     * <p>Called by PostingService inside the posting's transaction, with the account already
     * locked. No audit row: no person did this, and the reversal that caused it is audited.
     * That also keeps it usable from scheduled jobs later, where nobody is logged in.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void addNegativeBalanceFreezeIfMissing(LedgerAccount account, Instant now) {
        if (!freezeRepository
                .findAllByAccountIdAndTypeAndReleasedAtIsNull(account.getId(), FreezeType.NEGATIVE_BALANCE)
                .isEmpty()) {
            return;
        }
        AccountFreeze freeze = freezeRepository.saveAndFlush(new AccountFreeze(
                account.getId(),
                FreezeType.NEGATIVE_BALANCE,
                "Balance below the overdraft limit after a correction",
                null,
                null,
                now));
        addFreezeEvent("account.frozen", 1, account, freeze, now);
    }

    /**
     * §5.3: the balance is back to {@code >= -overdraftLimit}, so the NEGATIVE_BALANCE freeze
     * goes away by itself. Other freezes (MANUAL, FRAUD) stay: they have their own reasons.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseNegativeBalanceFreezes(LedgerAccount account, Instant now) {
        List<AccountFreeze> active = freezeRepository
                .findAllByAccountIdAndTypeAndReleasedAtIsNull(account.getId(), FreezeType.NEGATIVE_BALANCE);
        if (active.isEmpty()) {
            return;
        }
        for (AccountFreeze freeze : active) {
            freeze.release(null, "Balance recovered", now);
        }
        freezeRepository.flush();
        if (!freezeRepository.existsByAccountIdAndReleasedAtIsNull(account.getId())) {
            addFreezeEvent("account.unfrozen", 2, account, active.get(active.size() - 1), now);
        }
    }

    @Transactional(readOnly = true)
    public boolean isFrozen(long accountId) {
        return freezeRepository.existsByAccountIdAndReleasedAtIsNull(accountId);
    }

    @Transactional(readOnly = true)
    public List<AccountFreezeResponse> activeFreezes(long accountId) {
        return freezeRepository.findAllByAccountIdAndReleasedAtIsNullOrderByIdAsc(accountId)
                .stream()
                .map(AccountFreezeResponse::from)
                .toList();
    }

    private LedgerAccount lockCustomerAccount(long accountId) {
        List<LedgerAccount> lockedAccounts =
                accountRepository.findCustomerAccountsByIdInForUpdate(List.of(accountId));
        if (lockedAccounts.isEmpty()) {
            throw new NotFoundException("Customer account not found");
        }
        LedgerAccount account = lockedAccounts.get(0);
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        return account;
    }
}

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
     * The aggregate is the freeze itself, not the account: an account can hold several freezes, and
     * the account's @Version also moves for other reasons. Version 1 = created, 2 = released.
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

    /**
     * §5.3 and task 5.8: fraud-service raised a CRITICAL alert, so the account may no longer send money.
     * Idempotent by alert id: if this alert already has a freeze, even one released since, nothing
     * happens. A released one stays released: staff already decided about this alert.
     *
     * <p>Runs in the event consumer's transaction. No audit row: no person acted here, and
     * fraud-service keeps the alert itself.
     *
     * @return true if this call added the freeze
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean addFraudFreezeIfMissing(long accountId, long alertId, Instant now) {
        // Lock first: freezes of one account change one at a time, so two copies of the event can't
        // both see "no freeze yet". (uk_freeze_ext would still stop the second insert.)
        LedgerAccount account = lockCustomerAccount(accountId);
        String externalRef = Long.toString(alertId);
        if (freezeRepository.findByTypeAndExternalRef(FreezeType.FRAUD, externalRef).isPresent()) {
            return false;
        }
        AccountFreeze freeze = freezeRepository.saveAndFlush(new AccountFreeze(
                account.getId(),
                FreezeType.FRAUD,
                "Critical fraud alert " + alertId,
                externalRef,
                null,
                now));
        addFreezeEvent("account.frozen", 1, account, freeze, now);
        return true;
    }

    /**
     * §5.3 and task 5.8: the alert was a FALSE_POSITIVE, so its freeze goes, and only that one.
     * Nothing to do if the alert never froze the account (it wasn't CRITICAL) or it is already
     * released. {@code account.unfrozen} only if no other freeze is left.
     *
     * <p>Runs inside the caller's transaction, which runs the held transfer next: the account is
     * locked here and stays locked until that transaction ends.
     *
     * @return true if this call released the freeze
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean releaseFraudFreeze(long accountId, long alertId, Instant now) {
        LedgerAccount account = lockCustomerAccount(accountId);
        AccountFreeze freeze = freezeRepository
                .findByTypeAndExternalRef(FreezeType.FRAUD, Long.toString(alertId))
                .filter(found -> found.getAccountId() == accountId)
                .filter(found -> found.getReleasedAt() == null)
                .orElse(null);
        if (freeze == null) {
            return false;
        }
        freeze.release(null, "Fraud alert " + alertId + " resolved as FALSE_POSITIVE", now);
        freezeRepository.flush();
        if (!freezeRepository.existsByAccountIdAndReleasedAtIsNull(accountId)) {
            addFreezeEvent("account.unfrozen", 2, account, freeze, now);
        }
        return true;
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

    /**
     * Locks the account and <b>raises its {@code @Version}</b> (DESIGN §8.5 "Optimistic mode", task 6.7.2).
     * A freeze row changes, the account row doesn't, so without this its version would stay the same: an
     * optimistic transfer that read "no freeze" just before could still commit its debit after the freeze.
     * With the new version, that transfer's update finds no row and rolls back. Harmless in pessimistic
     * mode, where the lock alone already orders the two.
     */
    private LedgerAccount lockCustomerAccount(long accountId) {
        List<LedgerAccount> lockedAccounts =
                accountRepository.findCustomerAccountsByIdInForUpdate(List.of(accountId));
        if (lockedAccounts.isEmpty()) {
            throw new NotFoundException("Customer account not found");
        }
        LedgerAccount account = lockedAccounts.get(0);
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        entityManager.lock(account, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        return account;
    }
}

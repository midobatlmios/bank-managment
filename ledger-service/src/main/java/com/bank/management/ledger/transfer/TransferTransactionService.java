package com.bank.management.ledger.transfer;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.ledger.account.AccountFreezeRepository;
import com.bank.management.ledger.account.AccountFreezeService;
import com.bank.management.ledger.account.AccountStatus;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.idempotency.IdempotencyService;
import com.bank.management.ledger.journal.JournalEntry;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import com.bank.management.ledger.metrics.LedgerMetrics;
import com.bank.management.common.web.outbox.OutboxService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.bank.management.common.core.error.NotFoundException;
import java.time.Clock;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database transactions of a transfer (DESIGN §8.5 steps 6 and 7).
 *
 * <p>It is a separate bean from {@link TransferService} on purpose. {@code @Transactional}
 * works through a Spring proxy, so it only applies when the method is called from
 * <em>another</em> bean. TransferService calls {@link #complete}; if that throws, the
 * transaction is already rolled back, and TransferService then calls {@link #saveFailure},
 * which starts a brand-new transaction.
 */
@Service
public class TransferTransactionService {
    private static final Logger log = LoggerFactory.getLogger(TransferTransactionService.class);
    static final String JOURNAL_TYPE = "TRANSFER";
    static final String JOURNAL_SOURCE = "TRANSFER";
    /** DESIGN §8.5 "Held transfers": holds expire after 48 h. */
    static final Duration HOLD_DURATION = Duration.ofHours(48);

    private final LedgerAccountRepository accountRepository;
    private final AccountFreezeRepository freezeRepository;
    private final AccountFreezeService freezeService;
    private final TransferRepository transferRepository;
    private final PostingService postingService;
    private final OutboxService outboxService;
    private final IdempotencyService idempotencyService;
    private final EntityManager entityManager;
    private final ZoneId businessZone;
    private final Clock clock;
    private final LedgerMetrics metrics;
    private final TransferLocking locking;

    public TransferTransactionService(
            LedgerAccountRepository accountRepository,
            AccountFreezeRepository freezeRepository,
            AccountFreezeService freezeService,
            TransferRepository transferRepository,
            PostingService postingService,
            OutboxService outboxService,
            IdempotencyService idempotencyService,
            EntityManager entityManager,
            @Value("${banking.business-time-zone}") String businessZone,
            Clock clock,
            LedgerMetrics metrics,
            @Value("${banking.transfer.locking:pessimistic}") String locking) {
        this.clock = clock;
        this.metrics = metrics;
        this.locking = TransferLocking.fromSetting(locking);
        this.accountRepository = accountRepository;
        this.freezeRepository = freezeRepository;
        this.freezeService = freezeService;
        this.transferRepository = transferRepository;
        this.postingService = postingService;
        this.outboxService = outboxService;
        this.idempotencyService = idempotencyService;
        this.entityManager = entityManager;
        this.businessZone = ZoneId.of(businessZone);
    }

    /**
     * Step 6. READ COMMITTED is set <em>here</em>, where the transaction starts. Isolation only
     * applies when a transaction begins; PostingService joins this one, so its own setting is
     * ignored (§5.2).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransferResult complete(
            CheckedTransfer checked,
            String reference,
            FraudOutcome fraud,
            String scope,
            String idempotencyKey,
            String requestHash) {
        // 6.1 First statement: lock both accounts, ascending id. Optimistic mode (§8.5, task 6.7) only
        // reads them: their @Version, checked when PostingService updates them, protects 6.2 to 6.4.
        LockedAccounts accounts = locking == TransferLocking.OPTIMISTIC
                ? readBoth(checked.sourceAccountId(), checked.destinationAccountId())
                : lockBoth(checked.sourceAccountId(), checked.destinationAccountId());
        LedgerAccount source = accounts.source();
        LedgerAccount destination = accounts.destination();

        // 6.2 Re-check under the lock: the read-only checks ran before we held it.
        requireCanSend(accounts);

        // 6.3 Daily limit, only now that we hold the lock: two parallel transfers from the
        // same account wait for each other here, so both can't slip under the limit.
        Instant now = Instant.now(clock);
        requireWithinDailyLimit(source, checked.amount(), now, null);

        // 6.4 Post. Overdraft is checked inside PostingService (the only class that moves money).
        JournalEntryDraft draft = new JournalEntryDraft(
                JOURNAL_TYPE,
                JOURNAL_SOURCE,
                reference,
                checked.currency(),
                checked.description(),
                List.of(
                        new PostingLine(source.getId(), PostingDirection.DEBIT, checked.amount()),
                        new PostingLine(destination.getId(), PostingDirection.CREDIT, checked.amount())));
        JournalEntry entry = locking == TransferLocking.OPTIMISTIC
                ? postingService.postWithLoadedAccounts(draft, List.of(source, destination))
                : postingService.post(draft);

        // 6.5 Transfer row + outbox event + idempotency record, all in this same transaction.
        Transfer transfer = transferRepository.saveAndFlush(
                Transfer.completed(reference, checked, fraud, entry.getId(), now));
        outboxService.add(envelope(
                "transfer.completed",
                transfer,
                now,
                new TransferCompletedEvent(
                        reference,
                        checked.userId(),
                        checked.sourceAccountId(),
                        checked.destinationAccountId(),
                        checked.destinationOwnerUserId(),
                        checked.amount(),
                        checked.currency(),
                        fraud.decision().name())));
        TransferResponse response = TransferResponse.from(transfer);
        idempotencyService.store(scope, idempotencyKey, requestHash, 201, response);
        return new TransferResult(201, response);
    }

    /**
     * Step 7, called only after {@link #complete} rolled back. A new transaction saves the
     * FAILED row, so the customer's history (and a retry) shows what happened. No money moved.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveFailure(
            CheckedTransfer checked,
            String reference,
            FraudOutcome fraud,
            BusinessException failure,
            String scope,
            String idempotencyKey,
            String requestHash) {
        lockAccountsForShare(checked);
        Instant now = Instant.now(clock);
        String code = failure.getErrorCode().name();
        Transfer transfer = transferRepository.saveAndFlush(
                Transfer.failed(reference, checked, fraud, code, now));
        outboxService.add(envelope(
                "transfer.failed",
                transfer,
                now,
                new TransferFailedEvent(
                        reference,
                        checked.userId(),
                        checked.sourceAccountId(),
                        checked.destinationAccountId(),
                        checked.amount(),
                        checked.currency(),
                        code)));
        idempotencyService.store(
                scope,
                idempotencyKey,
                requestHash,
                failure.getErrorCode().httpStatus(),
                Map.of("code", code, "message", failure.getMessage()));
    }

    /**
     * Step 5, REVIEW or "fraud down and amount ≥ 2,000": save ON_HOLD and answer 202.
     * No money moves and no account is locked. The money transaction runs later, when the
     * hold is released (Phase 4). The held amount still counts toward the daily limit.
     */
    @Transactional
    public TransferResult saveHeld(
            CheckedTransfer checked,
            String reference,
            FraudOutcome fraud,
            HoldReason holdReason,
            String scope,
            String idempotencyKey,
            String requestHash) {
        lockAccountsForShare(checked);
        Instant now = Instant.now(clock);
        Transfer transfer = transferRepository.saveAndFlush(Transfer.onHold(
                reference, checked, fraud, holdReason, now.plus(HOLD_DURATION), now));
        outboxService.add(envelope(
                "transfer.held",
                transfer,
                now,
                new TransferHeldEvent(reference, checked.userId(), holdReason)));
        TransferResponse response = TransferResponse.from(transfer);
        idempotencyService.store(scope, idempotencyKey, requestHash, 202, response);
        return new TransferResult(202, response);
    }

    /** Step 5, BLOCK: save REJECTED. The caller then answers 422 TRANSFER_REJECTED. */
    @Transactional
    public void saveRejected(
            CheckedTransfer checked,
            String reference,
            FraudOutcome fraud,
            BusinessException rejection,
            String scope,
            String idempotencyKey,
            String requestHash) {
        lockAccountsForShare(checked);
        Instant now = Instant.now(clock);
        Transfer transfer = transferRepository.saveAndFlush(
                Transfer.rejected(reference, checked, fraud, now));
        outboxService.add(envelope(
                "transfer.rejected",
                transfer,
                now,
                new TransferRejectedEvent(
                        reference,
                        checked.userId(),
                        checked.sourceAccountId(),
                        checked.destinationAccountId(),
                        checked.amount(),
                        checked.currency())));
        idempotencyService.store(
                scope,
                idempotencyKey,
                requestHash,
                rejection.getErrorCode().httpStatus(),
                Map.of("code", rejection.getErrorCode().name(), "message", rejection.getMessage()));
    }

    /**
     * The owner cancels a held transfer. The row is locked first: a hold-expiry job or a
     * fraud resolution (Phase 4) could change it at the same moment, and only one may win.
     * §8.8: a cancel is published as {@code transfer.failed} with code CANCELLED.
     */
    @Transactional
    public TransferResponse cancel(long transferId, long userId) {
        Transfer transfer = transferRepository.findByIdForUpdate(transferId)
                .filter(found -> found.getUserId() == userId)
                .orElseThrow(() -> new NotFoundException("Transfer not found"));
        Instant now = Instant.now(clock);
        transfer.cancel(now);
        // Flush so @Version is bumped before we copy it into the event.
        transferRepository.saveAndFlush(transfer);
        outboxService.add(envelope(
                "transfer.failed",
                transfer,
                now,
                new TransferFailedEvent(
                        transfer.getReference(),
                        transfer.getUserId(),
                        transfer.getFromAccountId(),
                        transfer.getToAccountId(),
                        transfer.getAmount(),
                        transfer.getCurrency(),
                        transfer.getFailureCode())));
        return TransferResponse.from(transfer);
    }

    /**
     * The hold-expiry job, one transfer per transaction (DESIGN §5.6). The row is locked and
     * checked again: the customer may have cancelled it, or a fraud decision released it,
     * since the job listed it. Then there is nothing to do, and that is fine.
     *
     * @return true if this call expired the hold
     */
    @Transactional
    public boolean expireHold(long transferId) {
        Instant now = Instant.now(clock);
        Transfer transfer = transferRepository.findByIdForUpdate(transferId).orElse(null);
        if (transfer == null || !transfer.holdHasExpired(now)) {
            return false;
        }
        transfer.expire(now);
        // Flush so @Version is bumped before we copy it into the event.
        transferRepository.saveAndFlush(transfer);
        outboxService.add(envelope(
                "transfer.failed",
                transfer,
                now,
                new TransferFailedEvent(
                        transfer.getReference(),
                        transfer.getUserId(),
                        transfer.getFromAccountId(),
                        transfer.getToAccountId(),
                        transfer.getAmount(),
                        transfer.getCurrency(),
                        transfer.getFailureCode())));
        return true;
    }

    /**
     * Task 5.8: fraud-service resolved the alert of a held transfer as FALSE_POSITIVE. This is step 6
     * for that transfer: release the alert's freeze, lock, check, post, and mark it COMPLETED.
     *
     * <p>{@code REQUIRES_NEW}: the event consumer's transaction is already open. If the posting fails
     * (insufficient funds…), Spring marks the transaction it ran in "rollback only". In the consumer's
     * transaction that would undo everything, the FAILED status included. In a transaction of its own,
     * only this attempt rolls back, and {@link #failReleasedHold} then saves FAILED in another new one:
     * steps 6 and 7 of a normal transfer. The consumer's transaction holds no lock meanwhile (it has
     * only read {@code processed_events}), so these can't wait for it.
     *
     * <p>Lock order: the transfer row, then both accounts (ascending id). Nothing locks an account and
     * then a transfer row, so this can't deadlock with a normal transfer (§5.2).
     *
     * @throws BusinessException when the money can't move; nothing of this attempt is kept
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void runReleasedHold(String reference, long alertId, long alertAccountId) {
        Instant now = Instant.now(clock);
        Transfer transfer = lockedHold(reference, alertAccountId, now);
        if (transfer == null) {
            // Nothing to run (a BLOCK was rejected at once, or the hold ended): just lift the freeze.
            freezeService.releaseFraudFreeze(alertAccountId, alertId, now);
            return;
        }
        LockedAccounts accounts = lockBoth(transfer.getFromAccountId(), transfer.getToAccountId());
        // Before the checks: this alert's own freeze must not block its own transfer.
        freezeService.releaseFraudFreeze(alertAccountId, alertId, now);
        runHeld(transfer, accounts, now);
        log.info("Held transfer {} completed: fraud alert {} was a false positive", reference, alertId);
    }

    /**
     * Step 7 for a released hold, after {@link #runReleasedHold} rolled back: release the freeze
     * (that rollback undid it) and save FAILED with the reason. No money moved.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void failReleasedHold(String reference, long alertId, long alertAccountId, BusinessException failure) {
        Instant now = Instant.now(clock);
        Transfer transfer = lockedHold(reference, alertAccountId, now);
        freezeService.releaseFraudFreeze(alertAccountId, alertId, now);
        if (transfer == null) {
            return;
        }
        failHeld(transfer, failure, now);
        log.info("Held transfer {} failed after fraud alert {} was cleared: {}",
                reference, alertId, failure.getErrorCode());
    }

    /**
     * Task 5.8: the alert was CONFIRMED_FRAUD, so the held transfer never runs. The FRAUD freeze stays
     * (§5.3). Joins the consumer's transaction: nothing here can fail for a business reason.
     */
    @Transactional
    public void rejectHeldTransfer(String reference, long alertId, long alertAccountId) {
        Instant now = Instant.now(clock);
        Transfer transfer = lockedHold(reference, alertAccountId, now);
        if (transfer == null) {
            return;
        }
        rejectHeld(transfer, now);
        log.info("Held transfer {} rejected: fraud alert {} was confirmed", reference, alertId);
    }

    /**
     * Task 5.9: fraud-service answered the recheck of a hold made while it was down. The call itself
     * happened before, outside any transaction (like step 5). Here the row is locked and checked again:
     * the customer may have cancelled it, or a fraud event changed it, during the call.
     * <ul>
     *   <li>ALLOW: step 6 for the held transfer (lock order and daily limit as for a released hold).
     *   <li>REVIEW: still ON_HOLD, now FRAUD_REVIEW: staff decide through the alert. No event.
     *   <li>BLOCK: REJECTED.
     * </ul>
     * Not {@code REQUIRES_NEW}: the job has no transaction open, so this one starts its own.
     *
     * @throws BusinessException when ALLOW can't move the money; then call {@link #failRecheckedHold}
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RecheckOutcome applyRecheck(long transferId, FraudOutcome fraud) {
        Instant now = Instant.now(clock);
        Transfer transfer = lockedUnavailableHold(transferId, now);
        if (transfer == null) {
            return RecheckOutcome.NOTHING_TO_DO;
        }
        switch (fraud.decision()) {
            case ALLOW -> {
                LockedAccounts accounts = lockBoth(transfer.getFromAccountId(), transfer.getToAccountId());
                transfer.recordFraudRecheck(fraud, now);
                runHeld(transfer, accounts, now);
                return RecheckOutcome.COMPLETED;
            }
            case REVIEW -> {
                transfer.reviewHold(fraud, now);
                transferRepository.saveAndFlush(transfer);
                return RecheckOutcome.IN_REVIEW;
            }
            case BLOCK -> {
                transfer.recordFraudRecheck(fraud, now);
                rejectHeld(transfer, now);
                return RecheckOutcome.REJECTED;
            }
            default -> throw new IllegalArgumentException("A recheck needs a real answer, not " + fraud.decision());
        }
    }

    /** Step 7 for a rechecked hold, after {@link #applyRecheck} rolled back: save FAILED with the reason. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RecheckOutcome failRecheckedHold(long transferId, FraudOutcome fraud, BusinessException failure) {
        Instant now = Instant.now(clock);
        Transfer transfer = lockedUnavailableHold(transferId, now);
        if (transfer == null) {
            return RecheckOutcome.NOTHING_TO_DO;
        }
        transfer.recordFraudRecheck(fraud, now);
        failHeld(transfer, failure, now);
        return RecheckOutcome.FAILED;
    }

    /**
     * Step 6 for a held transfer whose accounts are locked: check, post, mark COMPLETED, write the event.
     * The held transfer is already in the day's sum, so the daily limit leaves it out and uses the day
     * it was created (§8.5 "Held transfers").
     */
    private void runHeld(Transfer transfer, LockedAccounts accounts, Instant now) {
        requireCanSend(accounts);
        requireWithinDailyLimit(accounts.source(), transfer.getAmount(), transfer.getCreatedAt(), transfer.getId());

        JournalEntry entry = postingService.post(new JournalEntryDraft(
                JOURNAL_TYPE,
                JOURNAL_SOURCE,
                transfer.getReference(),
                transfer.getCurrency(),
                transfer.getDescription(),
                List.of(
                        new PostingLine(transfer.getFromAccountId(), PostingDirection.DEBIT, transfer.getAmount()),
                        new PostingLine(transfer.getToAccountId(), PostingDirection.CREDIT, transfer.getAmount()))));
        transfer.completeHold(entry.getId(), now);
        transferRepository.saveAndFlush(transfer);
        outboxService.add(envelope(
                "transfer.completed",
                transfer,
                now,
                new TransferCompletedEvent(
                        transfer.getReference(),
                        transfer.getUserId(),
                        transfer.getFromAccountId(),
                        transfer.getToAccountId(),
                        accounts.destination().getOwnerUserId(),
                        transfer.getAmount(),
                        transfer.getCurrency(),
                        transfer.getFraudDecision().name())));
    }

    private void failHeld(Transfer transfer, BusinessException failure, Instant now) {
        String code = failure.getErrorCode().name();
        transfer.failHold(code, now);
        transferRepository.saveAndFlush(transfer);
        outboxService.add(envelope(
                "transfer.failed",
                transfer,
                now,
                new TransferFailedEvent(
                        transfer.getReference(),
                        transfer.getUserId(),
                        transfer.getFromAccountId(),
                        transfer.getToAccountId(),
                        transfer.getAmount(),
                        transfer.getCurrency(),
                        code)));
    }

    private void rejectHeld(Transfer transfer, Instant now) {
        transfer.rejectHold(now);
        transferRepository.saveAndFlush(transfer);
        outboxService.add(envelope(
                "transfer.rejected",
                transfer,
                now,
                new TransferRejectedEvent(
                        transfer.getReference(),
                        transfer.getUserId(),
                        transfer.getFromAccountId(),
                        transfer.getToAccountId(),
                        transfer.getAmount(),
                        transfer.getCurrency())));
    }

    /**
     * The hold a recheck is about, locked, if it still waits for fraud-service: ON_HOLD for
     * FRAUD_UNAVAILABLE and inside its 48 h (an expired hold is the expiry job's). Otherwise null.
     */
    private Transfer lockedUnavailableHold(long transferId, Instant now) {
        Transfer transfer = transferRepository.findByIdForUpdate(transferId).orElse(null);
        if (transfer == null
                || transfer.getStatus() != TransferStatus.ON_HOLD
                || transfer.getHoldReason() != HoldReason.FRAUD_UNAVAILABLE
                || transfer.holdHasExpired(now)) {
            return null;
        }
        return transfer;
    }

    /**
     * The transfer a fraud resolution is about, locked, if there is still something to decide: it is
     * ON_HOLD and its 48 h aren't over (an expired hold is the expiry job's). Otherwise null.
     */
    private Transfer lockedHold(String reference, long alertAccountId, Instant now) {
        Transfer transfer = transferRepository.findByReferenceForUpdate(reference).orElse(null);
        if (transfer == null) {
            log.warn("Fraud resolution for unknown transfer {}; nothing to run", reference);
            return null;
        }
        if (transfer.getFromAccountId() != alertAccountId) {
            // fraud-service copies the account from our own check request, so this is a bug: retry, then .dlq.
            throw new IllegalStateException("Fraud alert account " + alertAccountId
                    + " is not the source of transfer " + reference);
        }
        if (transfer.getStatus() != TransferStatus.ON_HOLD || transfer.holdHasExpired(now)) {
            log.info("Fraud resolution for transfer {}, which is {}; nothing to run", reference, transfer.getStatus());
            return null;
        }
        return transfer;
    }

    /**
     * Lock both accounts, ascending id (the query sorts), so two opposite transfers A→B and B→A
     * always lock in the same order and can't deadlock.
     */
    private LockedAccounts lockBoth(long sourceId, long destinationId) {
        // Timed (lock.wait, DESIGN §14): on a hot account this is where transfers queue up.
        Map<Long, LedgerAccount> locked = metrics.timeLockWait("transfer", "pessimistic", () -> accountRepository
                        .findCustomerAccountsByIdInForUpdate(List.of(sourceId, destinationId)))
                .stream()
                .collect(Collectors.toMap(LedgerAccount::getId, Function.identity()));
        return new LockedAccounts(refreshed(locked.get(sourceId)), refreshed(locked.get(destinationId)));
    }

    /**
     * Step 6.1 in optimistic mode: a plain read (READ COMMITTED gives the latest committed rows) and no
     * refresh. Still timed as {@code lock.wait}, tagged {@code optimistic}: it should be near zero.
     */
    private LockedAccounts readBoth(long sourceId, long destinationId) {
        Map<Long, LedgerAccount> read = metrics.timeLockWait("transfer", "optimistic", () -> accountRepository
                        .findCustomerAccountsByIdIn(List.of(sourceId, destinationId)))
                .stream()
                .collect(Collectors.toMap(LedgerAccount::getId, Function.identity()));
        LedgerAccount source = read.get(sourceId);
        LedgerAccount destination = read.get(destinationId);
        if (source == null || destination == null) {
            throw new IllegalStateException("Transfer account disappeared after the read-only checks");
        }
        return new LockedAccounts(source, destination);
    }

    /** Step 6.2: both accounts open and the source free of every freeze, checked under the lock. */
    private void requireCanSend(LockedAccounts accounts) {
        if (accounts.source().getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_CLOSED, "Source account is closed");
        }
        if (accounts.destination().getStatus() != AccountStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_CLOSED, "Destination account is closed");
        }
        if (freezeRepository.existsByAccountIdAndReleasedAtIsNull(accounts.source().getId())) {
            throw new BusinessException(ErrorCode.ACCOUNT_FROZEN, "Source account is frozen");
        }
    }

    /**
     * Step 6.3. {@code dayOf} picks the business day: now for a new transfer, the day it was created
     * for a released hold (that is the day its amount has counted toward since it was held).
     * {@code excludedTransferId} leaves that held transfer out of the sum; null for a new one.
     */
    private void requireWithinDailyLimit(
            LedgerAccount source,
            BigDecimal amount,
            Instant dayOf,
            Long excludedTransferId) {
        BigDecimal dailyLimit = source.getDailyTransferLimit();
        if (dailyLimit == null) {
            return;
        }
        BusinessDay today = BusinessDay.containing(dayOf, businessZone);
        BigDecimal usedToday = transferRepository.sumUsedToday(
                source.getId(), today.start(), today.end(), excludedTransferId);
        if (usedToday.add(amount).compareTo(dailyLimit) > 0) {
            throw new BusinessException(
                    ErrorCode.DAILY_LIMIT_EXCEEDED,
                    "Amount exceeds what is left of today's transfer limit");
        }
    }

    /**
     * First statement of every transaction that saves a transfer row without moving money.
     * The row's two foreign keys would make MySQL take shared locks on both accounts in
     * column order (from, then to). If "to" has the lower id, that is the opposite of the
     * money transaction's order, and the two can deadlock (DESIGN §5.2, found by concurrency
     * test 2). Taking the shared locks here, lowest id first, keeps one order for everyone.
     */
    private void lockAccountsForShare(CheckedTransfer checked) {
        accountRepository.findCustomerAccountsByIdInForShare(
                List.of(checked.sourceAccountId(), checked.destinationAccountId()));
    }

        /** §5.2 "no stale entities": make sure we use the row we just locked, not a cached copy. */
    private LedgerAccount refreshed(LedgerAccount account) {
        if (account == null) {
            // Both ids came from the read-only checks, so a missing row means it was deleted meanwhile.
            throw new IllegalStateException("Transfer account disappeared after the read-only checks");
        }
        entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        return account;
    }

    private record LockedAccounts(LedgerAccount source, LedgerAccount destination) {
    }

    private static <T> EventEnvelope<T> envelope(
            String eventType,
            Transfer transfer,
            Instant occurredAt,
            T payload) {
        return new EventEnvelope<>(
                UUID.randomUUID(),
                eventType,
                1,
                occurredAt,
                "ledger-service",
                "transfer:" + transfer.getId(),
                transfer.getVersion(),
                payload);
    }
}

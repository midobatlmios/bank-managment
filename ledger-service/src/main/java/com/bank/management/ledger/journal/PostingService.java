package com.bank.management.ledger.journal;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.ledger.account.AccountKind;
import com.bank.management.ledger.account.AccountStatus;
import com.bank.management.ledger.account.AccountFreezeRepository;
import com.bank.management.ledger.account.AccountFreezeService;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.account.SystemAccountIds;
import com.bank.management.ledger.metrics.LedgerMetrics;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PostingService {
    private final LedgerAccountRepository accountRepository;
    private final JournalEntryRepository journalEntryRepository;
    private final PostingRepository postingRepository;
    private final AccountFreezeRepository freezeRepository;
    private final AccountFreezeService freezeService;
    private final EntityManager entityManager;
    private final SystemAccountIds systemAccountIds;
    private final Clock clock;
    private final LedgerMetrics metrics;

    public PostingService(
            LedgerAccountRepository accountRepository,
            JournalEntryRepository journalEntryRepository,
            PostingRepository postingRepository,
            AccountFreezeRepository freezeRepository,
            AccountFreezeService freezeService,
            EntityManager entityManager,
            SystemAccountIds systemAccountIds,
            Clock clock,
            LedgerMetrics metrics) {
        this.clock = clock;
        this.metrics = metrics;
        this.accountRepository = accountRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.postingRepository = postingRepository;
        this.freezeRepository = freezeRepository;
        this.freezeService = freezeService;
        this.entityManager = entityManager;
        this.systemAccountIds = systemAccountIds;
    }

    /** A normal posting: freezes and the overdraft limit apply to every customer debit. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JournalEntry post(JournalEntryDraft draft) {
        return post(draft, false, null, null, null);
    }

    /**
     * An optimistic transfer (DESIGN §8.5 "Optimistic mode", task 6.7.2). The caller read the customer
     * accounts in this transaction <b>without</b> a lock; the same rules apply as in {@link #post}.
     *
     * <ul>
     *   <li>No lock query and no refresh: the {@code @Version} each account had when the caller read it
     *       is what protects every check made since (status, freezes, daily limit, overdraft). A refresh
     *       would load a newer version and hide a change made in between.</li>
     *   <li>The accounts are updated (ascending id) and flushed <b>before</b> the entry and postings
     *       are inserted. Inserting a posting takes a shared lock on its account (foreign key); two
     *       transactions holding it would then deadlock when both update the account. Updating first,
     *       the second one waits for the row lock and then finds the version changed.</li>
     *   <li>Another transaction changed an account since the read → {@code ObjectOptimisticLockingFailureException}
     *       (a Spring {@code OptimisticLockingFailureException}), and the whole transaction rolls back.</li>
     * </ul>
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.MANDATORY)
    public JournalEntry postWithLoadedAccounts(JournalEntryDraft draft, Collection<LedgerAccount> loadedAccounts) {
        return post(draft, false, null, null, loadedAccounts);
    }

    /**
     * A bank correction, i.e. a reversal (DESIGN §8.4). It <b>always applies</b>: freezes and
     * the overdraft limit don't stop it, because a wrong entry must be fixable. Two things
     * still stop it: a CLOSED account (ACCOUNT_CLOSED) and unbalanced lines (always checked).
     * If an account ends below {@code -overdraftLimit}, a NEGATIVE_BALANCE freeze is added (§5.3).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JournalEntry postCorrection(JournalEntryDraft draft, long reversesEntryId, long createdBy) {
        return post(draft, true, reversesEntryId, createdBy, null);
    }

    private JournalEntry post(
            JournalEntryDraft draft,
            boolean correction,
            Long reversesEntryId,
            Long createdBy,
            Collection<LedgerAccount> loadedAccounts) {
        boolean optimistic = loadedAccounts != null;
        List<Long> accountIds = draft.lines().stream()
                .map(PostingLine::accountId)
                .distinct()
                .sorted()
                .toList();

        // System accounts stay out of the lock query entirely: InnoDB would lock the vault row
        // just for reading it, even though "kind = CUSTOMER" then drops it, and every deposit
        // would wait for the previous one (DESIGN §4, found by concurrency test 5).
        List<Long> customerIds = accountIds.stream()
                .filter(id -> !systemAccountIds.isSystemAccount(id))
                .toList();
        List<LedgerAccount> lockedCustomers = optimistic
                ? loadedCustomers(loadedAccounts, customerIds)
                : customerIds.isEmpty()
                ? List.of()
                // Timed (lock.wait, DESIGN §14). Inside a transfer the accounts are already locked, so
                // this one is near zero; deposits, cash and jobs really wait here.
                : metrics.timeLockWait("posting", "pessimistic",
                        () -> accountRepository.findCustomerAccountsByIdInForUpdate(customerIds));
        if (!optimistic) {
            for (LedgerAccount account : lockedCustomers) {
                entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
            }
        }

        Map<Long, LedgerAccount> accountsById = new HashMap<>();
        lockedCustomers.forEach(account -> accountsById.put(account.getId(), account));

        Set<Long> remainingIds = new HashSet<>(accountIds);
        remainingIds.removeAll(accountsById.keySet());
        if (!remainingIds.isEmpty()) {
            for (LedgerAccount account : accountRepository.findAllById(remainingIds)) {
                // Guard: only system accounts may be posted to without a lock.
                if (account.getKind() != AccountKind.SYSTEM) {
                    throw new IllegalStateException(
                            "Account " + account.getId() + " is a customer account but was not locked");
                }
                accountsById.put(account.getId(), account);
            }
        }
        if (accountsById.size() != accountIds.size()) {
            throw new NotFoundException("One or more posting accounts were not found");
        }

        Map<Long, String> accountCurrencies = new HashMap<>();
        for (Long accountId : accountIds) {
            LedgerAccount account = accountsById.get(accountId);
            if (account.getStatus() != AccountStatus.ACTIVE) {
                throw new BusinessException(
                        ErrorCode.ACCOUNT_CLOSED,
                        "Posting account is not active");
            }
            accountCurrencies.put(accountId, account.getCurrency());
        }
        draft.validateAccountCurrencies(accountCurrencies);

        Map<Long, BigDecimal> projectedBalances = new HashMap<>();
        List<PendingPosting> pendingPostings = new ArrayList<>(draft.lines().size());
        for (PostingLine line : draft.lines()) {
            LedgerAccount account = accountsById.get(line.accountId());
            BigDecimal balanceAfter = null;
            if (account.getKind() == AccountKind.CUSTOMER) {
                if (!correction
                        && line.direction() == PostingDirection.DEBIT
                        && freezeRepository.existsByAccountIdAndReleasedAtIsNull(account.getId())) {
                    throw new BusinessException(
                            ErrorCode.ACCOUNT_FROZEN,
                            "Debits are not allowed on a frozen account");
                }
                BigDecimal previousBalance = projectedBalances.getOrDefault(
                        account.getId(),
                        account.getBalance());
                BigDecimal nextBalance = line.direction() == PostingDirection.CREDIT
                        ? previousBalance.add(line.amount())
                        : previousBalance.subtract(line.amount());
                if (!correction
                        && line.direction() == PostingDirection.DEBIT
                        && nextBalance.compareTo(account.getOverdraftLimit().negate()) < 0) {
                    throw new BusinessException(
                            ErrorCode.INSUFFICIENT_FUNDS,
                            "Posting would exceed the account overdraft limit");
                }
                projectedBalances.put(account.getId(), nextBalance);
                balanceAfter = nextBalance;
            }
            pendingPostings.add(new PendingPosting(account, line, balanceAfter));
        }

        Instant createdAt = Instant.now(clock);
        if (optimistic) {
            // UPDATE ... WHERE id = ? AND version = ?, ascending id, before any insert (see the javadoc).
            new TreeMap<>(projectedBalances).forEach((accountId, balance) ->
                    accountsById.get(accountId).applyPostedBalance(balance, createdAt));
            accountRepository.flush();
        }
        JournalEntry entry;
        try {
            entry = journalEntryRepository.saveAndFlush(
                    new JournalEntry(draft, reversesEntryId, createdBy, createdAt));
        } catch (DataIntegrityViolationException exception) {
            if (isSourceDuplicate(exception)) {
                throw new BusinessException(
                        ErrorCode.DUPLICATE,
                        "A journal entry already exists for this source and reference");
            }
            throw exception;
        }

        List<Posting> postings = pendingPostings.stream()
                .map(pending -> new Posting(
                        entry,
                        pending.account(),
                        pending.line(),
                        pending.balanceAfter(),
                        createdAt))
                .toList();
        postingRepository.saveAll(postings);
        postingRepository.flush();
        if (!optimistic) {
            projectedBalances.forEach((accountId, balance) ->
                    accountsById.get(accountId).applyPostedBalance(balance, createdAt));
        }
        updateNegativeBalanceFreezes(projectedBalances, accountsById, correction, createdAt);
        return entry;
    }

    /** The caller's accounts, in id order. Every customer account of the entry must be one of them. */
    private static List<LedgerAccount> loadedCustomers(Collection<LedgerAccount> loaded, List<Long> customerIds) {
        Map<Long, LedgerAccount> byId = new HashMap<>();
        loaded.forEach(account -> byId.put(account.getId(), account));
        List<LedgerAccount> customers = new ArrayList<>(customerIds.size());
        for (Long id : customerIds) {
            LedgerAccount account = byId.get(id);
            if (account == null) {
                throw new IllegalStateException("Account " + id + " is a customer account but was not loaded");
            }
            customers.add(account);
        }
        return customers;
    }

    /**
     * §5.3, the NEGATIVE_BALANCE freeze. Only a correction can push a balance below
     * {@code -overdraftLimit} (a normal debit is refused before that), so only a correction
     * adds the freeze. Any posting that brings the balance back releases it. We still hold
     * the account locks here, so the freeze always matches the balance just written.
     */
    private void updateNegativeBalanceFreezes(
            Map<Long, BigDecimal> newBalances,
            Map<Long, LedgerAccount> accountsById,
            boolean correction,
            Instant now) {
        newBalances.forEach((accountId, balance) -> {
            LedgerAccount account = accountsById.get(accountId);
            boolean belowLimit = balance.compareTo(account.getOverdraftLimit().negate()) < 0;
            if (belowLimit && correction) {
                freezeService.addNegativeBalanceFreezeIfMissing(account, now);
            } else if (!belowLimit) {
                freezeService.releaseNegativeBalanceFreezes(account, now);
            }
        });
    }

    private record PendingPosting(
            LedgerAccount account,
            PostingLine line,
            BigDecimal balanceAfter) {
    }

    /**
     * True when the insert broke one of the two "this already exists" keys: {@code uk_source}
     * (same source and reference) or the unique {@code reverses_entry_id} (an entry reversed
     * twice). Two reversals of one entry racing each other can hit either one first.
     */
    private boolean isSourceDuplicate(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && isDuplicateKeyName(violation.getConstraintName())) {
                return true;
            }
            if (cause instanceof SQLException sqlException
                    && sqlException.getErrorCode() == 1062
                    && sqlException.getMessage() != null
                    && (sqlException.getMessage().toLowerCase().contains("uk_source")
                            || sqlException.getMessage().toLowerCase().contains("reverses_entry_id"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDuplicateKeyName(String constraintName) {
        return constraintName != null
                && (constraintName.toLowerCase().endsWith("uk_source")
                        || constraintName.toLowerCase().endsWith("reverses_entry_id"));
    }
}

package com.bank.management.ledger.journal;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.ledger.account.AccountKind;
import com.bank.management.ledger.account.AccountStatus;
import com.bank.management.ledger.account.AccountFreezeRepository;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PostingService {
    private final LedgerAccountRepository accountRepository;
    private final JournalEntryRepository journalEntryRepository;
    private final PostingRepository postingRepository;
    private final AccountFreezeRepository freezeRepository;
    private final EntityManager entityManager;

    public PostingService(
            LedgerAccountRepository accountRepository,
            JournalEntryRepository journalEntryRepository,
            PostingRepository postingRepository,
            AccountFreezeRepository freezeRepository,
            EntityManager entityManager) {
        this.accountRepository = accountRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.postingRepository = postingRepository;
        this.freezeRepository = freezeRepository;
        this.entityManager = entityManager;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JournalEntry post(JournalEntryDraft draft) {
        List<Long> accountIds = draft.lines().stream()
                .map(PostingLine::accountId)
                .distinct()
                .sorted()
                .toList();

        List<LedgerAccount> lockedCustomers =
                accountRepository.findCustomerAccountsByIdInForUpdate(accountIds);
        for (LedgerAccount account : lockedCustomers) {
            entityManager.refresh(account, LockModeType.PESSIMISTIC_WRITE);
        }

        Map<Long, LedgerAccount> accountsById = new HashMap<>();
        lockedCustomers.forEach(account -> accountsById.put(account.getId(), account));

        Set<Long> remainingIds = new HashSet<>(accountIds);
        remainingIds.removeAll(accountsById.keySet());
        if (!remainingIds.isEmpty()) {
            accountRepository.findAllById(remainingIds)
                    .forEach(account -> accountsById.put(account.getId(), account));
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
                if (line.direction() == PostingDirection.DEBIT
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
                if (line.direction() == PostingDirection.DEBIT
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

        Instant createdAt = Instant.now();
        JournalEntry entry;
        try {
            entry = journalEntryRepository.saveAndFlush(new JournalEntry(draft, null, createdAt));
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
        projectedBalances.forEach((accountId, balance) ->
                accountsById.get(accountId).applyPostedBalance(balance, createdAt));
        return entry;
    }

    private record PendingPosting(
            LedgerAccount account,
            PostingLine line,
            BigDecimal balanceAfter) {
    }

    private boolean isSourceDuplicate(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && "uk_source".equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
            if (cause instanceof SQLException sqlException
                    && sqlException.getErrorCode() == 1062
                    && sqlException.getMessage() != null
                    && sqlException.getMessage().toLowerCase().contains("uk_source")) {
                return true;
            }
        }
        return false;
    }
}

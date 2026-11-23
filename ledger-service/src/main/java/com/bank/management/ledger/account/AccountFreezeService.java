package com.bank.management.ledger.account;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.security.CurrentUserProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountFreezeService {
    private final AccountFreezeRepository freezeRepository;
    private final LedgerAccountRepository accountRepository;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;
    private final EntityManager entityManager;

    public AccountFreezeService(
            AccountFreezeRepository freezeRepository,
            LedgerAccountRepository accountRepository,
            CurrentUserProvider currentUserProvider,
            AuditService auditService,
            EntityManager entityManager) {
        this.freezeRepository = freezeRepository;
        this.accountRepository = accountRepository;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
        this.entityManager = entityManager;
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
                Instant.now()));
        auditService.record(
                "ACCOUNT_FREEZE_CREATED",
                "ACCOUNT",
                Long.toString(accountId),
                Map.of("freezeId", freeze.getId(), "type", freeze.getType(), "reason", reason));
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

        Instant releasedAt = Instant.now();
        freeze.release(currentUser.userId(), note, releasedAt);
        auditService.record(
                "ACCOUNT_FREEZE_RELEASED",
                "ACCOUNT",
                Long.toString(accountId),
                Map.of(
                        "freezeId", freeze.getId(),
                        "type", freeze.getType(),
                        "note", note == null ? "" : note));
        return AccountFreezeResponse.from(freeze);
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

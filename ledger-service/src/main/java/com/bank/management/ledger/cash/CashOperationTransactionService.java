package com.bank.management.ledger.cash;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.ledger.account.AccountKind;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.idempotency.IdempotencyService;
import com.bank.management.ledger.journal.JournalEntry;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import com.bank.management.common.web.outbox.OutboxService;
import java.time.Clock;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CashOperationTransactionService {
    static final BigDecimal APPROVAL_THRESHOLD = new BigDecimal("50000.00");

    private final CashOperationRepository operationRepository;
    private final LedgerAccountRepository accountRepository;
    private final PostingService postingService;
    private final AuditService auditService;
    private final OutboxService outboxService;
    private final IdempotencyService idempotencyService;
    private final Clock clock;

    public CashOperationTransactionService(
            CashOperationRepository operationRepository,
            LedgerAccountRepository accountRepository,
            PostingService postingService,
            AuditService auditService,
            OutboxService outboxService,
            IdempotencyService idempotencyService,
            Clock clock) {
        this.clock = clock;
        this.operationRepository = operationRepository;
        this.accountRepository = accountRepository;
        this.postingService = postingService;
        this.auditService = auditService;
        this.outboxService = outboxService;
        this.idempotencyService = idempotencyService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CashOperationResult createCompleted(
            CashOperationRequest request,
            CashOperationType type,
            long cashVaultAccountId,
            long accountOwnerId,
            String currency,
            long requestedBy,
            String reference,
            String scope,
            String idempotencyKey,
            String requestHash) {
        JournalEntry entry = post(request.accountId(), request.amount(), type, cashVaultAccountId, currency, reference);

        Instant now = Instant.now(clock);
        CashOperation operation = operationRepository.saveAndFlush(new CashOperation(
                reference,
                type,
                request.accountId(),
                request.amount(),
                currency,
                CashOperationStatus.COMPLETED,
                requestedBy,
                null,
                entry.getId(),
                now));
        CashOperationResponse response = CashOperationResponse.from(operation);
        recordCompletion(operation, accountOwnerId, "CASH_OPERATION_COMPLETED", now);
        idempotencyService.store(scope, idempotencyKey, requestHash, 201, response);
        return new CashOperationResult(201, response);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CashOperationResult approve(
            long operationId,
            long accountId,
            long approverId,
            String scope,
            String idempotencyKey,
            String requestHash) {
        List<LedgerAccount> lockedCustomerAccounts =
                accountRepository.findCustomerAccountsByIdInForUpdate(List.of(accountId));
        if (lockedCustomerAccounts.isEmpty()) {
            throw new NotFoundException("Customer account not found");
        }
        LedgerAccount customer = lockedCustomerAccounts.get(0);
        CashOperation operation = operationRepository.findByIdForUpdate(operationId)
                .orElseThrow(() -> new NotFoundException("Cash operation not found"));
        requirePendingApproval(operation, Instant.now(clock));
        requireDifferentRequester(operation, approverId);
        if (operation.getAccountId() != accountId) {
            throw new IllegalStateException("Cash operation account changed while being approved");
        }

        LedgerAccount cashVault = accountRepository.findBySystemCode("CASH_VAULT_MAD")
                .orElseThrow(() -> new IllegalStateException("CASH_VAULT_MAD system account is missing"));
        if (cashVault.getKind() != AccountKind.SYSTEM) {
            throw new IllegalStateException("CASH_VAULT_MAD must be a system account");
        }
        JournalEntry entry = post(
                accountId,
                operation.getAmount(),
                operation.getType(),
                cashVault.getId(),
                operation.getCurrency(),
                operation.getReference());
        Instant now = Instant.now(clock);
        operation.complete(approverId, entry.getId(), now);
        operationRepository.saveAndFlush(operation);

        CashOperationResponse response = CashOperationResponse.from(operation);
        recordCompletion(operation, customer.getOwnerUserId(), "CASH_OPERATION_APPROVED", now);
        idempotencyService.store(scope, idempotencyKey, requestHash, 200, response);
        return new CashOperationResult(200, response);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CashOperationResult reject(
            long operationId,
            long actorId,
            String scope,
            String idempotencyKey,
            String requestHash) {
        CashOperation operation = operationRepository.findByIdForUpdate(operationId)
                .orElseThrow(() -> new NotFoundException("Cash operation not found"));
        requirePendingApproval(operation, Instant.now(clock));
        requireDifferentRequester(operation, actorId);

        operation.reject(Instant.now(clock));
        operationRepository.saveAndFlush(operation);
        CashOperationResponse response = CashOperationResponse.from(operation);
        auditService.record(
                "CASH_OPERATION_REJECTED",
                "CASH_OPERATION",
                operation.getReference(),
                Map.of("type", operation.getType(), "accountId", operation.getAccountId()));
        idempotencyService.store(scope, idempotencyKey, requestHash, 200, response);
        return new CashOperationResult(200, response);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveApprovalFailure(
            long operationId,
            long approverId,
            String scope,
            String idempotencyKey,
            String requestHash,
            String failureCode,
            String failureMessage) {
        CashOperation operation = operationRepository.findByIdForUpdate(operationId)
                .orElseThrow(() -> new NotFoundException("Cash operation not found"));
        requirePendingApproval(operation, Instant.now(clock));
        requireDifferentRequester(operation, approverId);

        operation.fail(failureCode, Instant.now(clock));
        operationRepository.saveAndFlush(operation);
        auditService.record(
                "CASH_OPERATION_FAILED",
                "CASH_OPERATION",
                operation.getReference(),
                Map.of(
                        "type", operation.getType(),
                        "accountId", operation.getAccountId(),
                        "amount", operation.getAmount(),
                        "failureCode", failureCode));
        idempotencyService.store(
                scope,
                idempotencyKey,
                requestHash,
                422,
                Map.of("code", failureCode, "message", failureMessage));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CashOperationResult createPendingApproval(
            CashOperationRequest request,
            CashOperationType type,
            long accountOwnerId,
            String currency,
            long requestedBy,
            String reference,
            String scope,
            String idempotencyKey,
            String requestHash) {
        if (request.amount().compareTo(APPROVAL_THRESHOLD) < 0) {
            throw new IllegalArgumentException("Only operations at or above the approval threshold may be pending");
        }

        Instant now = Instant.now(clock);
        CashOperation operation = operationRepository.saveAndFlush(new CashOperation(
                reference,
                type,
                request.accountId(),
                request.amount(),
                currency,
                CashOperationStatus.PENDING_APPROVAL,
                requestedBy,
                null,
                null,
                now));
        CashOperationResponse response = CashOperationResponse.from(operation);
        // Tells the other employees that someone must approve it (DESIGN §10, task 4.13). In the
        // same transaction as the row, like every outbox event: no pending operation without its
        // alert, and no alert for an operation that was rolled back. Version 0: cash.completed,
        // if it is approved later, is version 1 of the same operation.
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                "cash.approval-requested",
                1,
                now,
                "ledger-service",
                "cash_operation:" + reference,
                0,
                new CashApprovalRequestedEvent(
                        reference,
                        request.accountId(),
                        accountOwnerId,
                        requestedBy,
                        type,
                        request.amount(),
                        currency)));
        auditService.record(
                "CASH_OPERATION_PENDING_APPROVAL",
                "CASH_OPERATION",
                reference,
                Map.of(
                        "type", type,
                        "accountId", request.accountId(),
                        "amount", request.amount(),
                        "currency", currency));
        idempotencyService.store(scope, idempotencyKey, requestHash, 202, response);
        return new CashOperationResult(202, response);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void saveFailure(
            CashOperationRequest request,
            CashOperationType type,
            String currency,
            long requestedBy,
            String reference,
            String scope,
            String idempotencyKey,
            String requestHash,
            String failureCode,
            String failureMessage) {
        Instant now = Instant.now(clock);
        operationRepository.saveAndFlush(new CashOperation(
                reference,
                type,
                request.accountId(),
                request.amount(),
                currency,
                CashOperationStatus.FAILED,
                requestedBy,
                failureCode,
                null,
                now));
        auditService.record(
                "CASH_OPERATION_FAILED",
                "CASH_OPERATION",
                reference,
                Map.of(
                        "type", type,
                        "accountId", request.accountId(),
                        "amount", request.amount(),
                        "currency", currency,
                        "failureCode", failureCode));
        idempotencyService.store(
                scope,
                idempotencyKey,
                requestHash,
                422,
                Map.of("code", failureCode, "message", failureMessage));
    }

    private JournalEntry post(
            long accountId,
            BigDecimal amount,
            CashOperationType type,
            long cashVaultAccountId,
            String currency,
            String reference) {
        PostingLine customerLine = new PostingLine(
                accountId,
                type == CashOperationType.DEPOSIT ? PostingDirection.CREDIT : PostingDirection.DEBIT,
                amount);
        PostingLine vaultLine = new PostingLine(
                cashVaultAccountId,
                type == CashOperationType.DEPOSIT ? PostingDirection.DEBIT : PostingDirection.CREDIT,
                amount);
        return postingService.post(new JournalEntryDraft(
                type.name(),
                "CASH_DESK",
                reference,
                currency,
                null,
                type == CashOperationType.DEPOSIT
                        ? List.of(vaultLine, customerLine)
                        : List.of(customerLine, vaultLine)));
    }

    private void recordCompletion(
            CashOperation operation,
            long accountOwnerId,
            String auditAction,
            Instant occurredAt) {
        outboxService.add(new EventEnvelope<>(
                UUID.randomUUID(),
                "cash.completed",
                1,
                occurredAt,
                "ledger-service",
                "cash_operation:" + operation.getReference(),
                1,
                new CashCompletedEvent(
                        operation.getReference(),
                        operation.getAccountId(),
                        accountOwnerId,
                        operation.getType(),
                        operation.getAmount(),
                        operation.getCurrency())));
        auditService.record(
                auditAction,
                "CASH_OPERATION",
                operation.getReference(),
                Map.of(
                        "type", operation.getType(),
                        "accountId", operation.getAccountId(),
                        "amount", operation.getAmount(),
                        "currency", operation.getCurrency()));
    }

    private void requirePendingApproval(CashOperation operation, Instant now) {
        if (operation.getStatus() != CashOperationStatus.PENDING_APPROVAL) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE,
                    "Only pending cash operations can be approved or rejected");
        }
        // The 24 h rule holds even if the expiry job has not run yet (it runs every 5 minutes).
        if (operation.approvalWindowClosed(now)) {
            throw new BusinessException(
                    ErrorCode.INVALID_STATE,
                    "The cash operation expired: it was not approved within 24 hours");
        }
    }

    /**
     * The cash approval expiry job, one operation per transaction (DESIGN §5.6). Locked and
     * checked again: an employee may have approved or rejected it since the job listed it.
     * No audit row: this is the system, not a staff action (§5.7).
     *
     * @return true if this call expired the operation
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean expirePendingApproval(long operationId) {
        Instant now = Instant.now(clock);
        CashOperation operation = operationRepository.findByIdForUpdate(operationId).orElse(null);
        if (operation == null
                || operation.getStatus() != CashOperationStatus.PENDING_APPROVAL
                || !operation.approvalWindowClosed(now)) {
            return false;
        }
        operation.expire(now);
        operationRepository.saveAndFlush(operation);
        return true;
    }

    private void requireDifferentRequester(CashOperation operation, long actorId) {
        if (operation.getRequestedBy() == actorId) {
            throw new BusinessException(
                    ErrorCode.FORBIDDEN,
                    "The requester cannot approve or reject their own cash operation");
        }
    }
}

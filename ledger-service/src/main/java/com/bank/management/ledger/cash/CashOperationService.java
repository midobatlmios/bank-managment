package com.bank.management.ledger.cash;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.security.CurrentUser;
import com.bank.management.ledger.account.AccountKind;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.account.LedgerAccountRepository;
import com.bank.management.ledger.idempotency.IdempotencyRecord;
import com.bank.management.ledger.idempotency.IdempotencyReplayException;
import com.bank.management.ledger.idempotency.IdempotencyService;
import com.bank.management.ledger.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class CashOperationService {
    private static final String CASH_VAULT_SYSTEM_CODE = "CASH_VAULT_MAD";

    private final LedgerAccountRepository accountRepository;
    private final CashOperationRepository operationRepository;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyService idempotencyService;
    private final CashOperationTransactionService transactionService;
    private final ObjectMapper objectMapper;

    public CashOperationService(
            LedgerAccountRepository accountRepository,
            CashOperationRepository operationRepository,
            CurrentUserProvider currentUserProvider,
            IdempotencyService idempotencyService,
            CashOperationTransactionService transactionService,
            ObjectMapper objectMapper) {
        this.accountRepository = accountRepository;
        this.operationRepository = operationRepository;
        this.currentUserProvider = currentUserProvider;
        this.idempotencyService = idempotencyService;
        this.transactionService = transactionService;
        this.objectMapper = objectMapper;
    }

    public CashOperationResult deposit(String idempotencyKey, CashOperationRequest request) {
        return create(CashOperationType.DEPOSIT, idempotencyKey, request);
    }

    public CashOperationResult withdraw(String idempotencyKey, CashOperationRequest request) {
        return create(CashOperationType.WITHDRAWAL, idempotencyKey, request);
    }

    @Transactional(readOnly = true)
    public List<CashOperationResponse> findOperations(CashOperationStatus status) {
        return operationRepository.findAllByStatusOrderByCreatedAtAscIdAsc(status).stream()
                .map(CashOperationResponse::from)
                .toList();
    }

    public CashOperationResult approve(long operationId, String idempotencyKey) {
        validateIdempotencyKey(idempotencyKey);
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        String scope = "cash:" + currentUser.userId();
        String requestHash = hashAction("APPROVE", operationId);
        var existing = idempotencyService.find(scope, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return replay(existing.orElseThrow());
        }

        CashOperation operation = operationRepository.findById(operationId)
                .orElseThrow(() -> new NotFoundException("Cash operation not found"));
        try {
            return transactionService.approve(
                    operationId,
                    operation.getAccountId(),
                    currentUser.userId(),
                    scope,
                    idempotencyKey,
                    requestHash);
        } catch (IdempotencyReplayException exception) {
            return replay(exception.getStoredResponse());
        } catch (BusinessException exception) {
            if (exception.getErrorCode() == ErrorCode.INVALID_STATE) {
                return replayOrThrow(exception, scope, idempotencyKey, requestHash);
            }
            if (!isCashOperationFailure(exception.getErrorCode())) {
                throw exception;
            }
            try {
                transactionService.saveApprovalFailure(
                        operationId,
                        currentUser.userId(),
                        scope,
                        idempotencyKey,
                        requestHash,
                        exception.getErrorCode().name(),
                        exception.getMessage());
            } catch (IdempotencyReplayException replayException) {
                return replay(replayException.getStoredResponse());
            } catch (BusinessException stateException) {
                if (stateException.getErrorCode() == ErrorCode.INVALID_STATE) {
                    return replayOrThrow(stateException, scope, idempotencyKey, requestHash);
                }
                throw stateException;
            }
            throw exception;
        }
    }

    public CashOperationResult reject(long operationId, String idempotencyKey) {
        validateIdempotencyKey(idempotencyKey);
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        String scope = "cash:" + currentUser.userId();
        String requestHash = hashAction("REJECT", operationId);
        var existing = idempotencyService.find(scope, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return replay(existing.orElseThrow());
        }

        try {
            return transactionService.reject(
                    operationId,
                    currentUser.userId(),
                    scope,
                    idempotencyKey,
                    requestHash);
        } catch (IdempotencyReplayException exception) {
            return replay(exception.getStoredResponse());
        } catch (BusinessException exception) {
            if (exception.getErrorCode() == ErrorCode.INVALID_STATE) {
                return replayOrThrow(exception, scope, idempotencyKey, requestHash);
            }
            throw exception;
        }
    }

    private CashOperationResult create(
            CashOperationType type,
            String idempotencyKey,
            CashOperationRequest request) {
        validateIdempotencyKey(idempotencyKey);
        CurrentUser currentUser = currentUserProvider.getCurrentUser();
        String scope = "cash:" + currentUser.userId();
        String requestHash = idempotencyService.hashRequest(
                new CashOperationHashRequest(type, request.accountId(), request.amount()));
        var existing = idempotencyService.find(scope, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return replay(existing.orElseThrow());
        }

        LedgerAccount customer = accountRepository.findCustomerAccountById(request.accountId())
                .orElseThrow(() -> new NotFoundException("Customer account not found"));
        LedgerAccount cashVault = accountRepository.findBySystemCode(CASH_VAULT_SYSTEM_CODE)
                .orElseThrow(() -> new IllegalStateException("CASH_VAULT_MAD system account is missing"));
        if (cashVault.getKind() != AccountKind.SYSTEM) {
            throw new IllegalStateException("CASH_VAULT_MAD must be a system account");
        }

        String reference = UUID.randomUUID().toString();
        try {
            if (request.amount().compareTo(CashOperationTransactionService.APPROVAL_THRESHOLD) >= 0) {
                return transactionService.createPendingApproval(
                        request,
                        type,
                        customer.getCurrency(),
                        currentUser.userId(),
                        reference,
                        scope,
                        idempotencyKey,
                        requestHash);
            }
            return transactionService.createCompleted(
                    request,
                    type,
                    cashVault.getId(),
                    customer.getOwnerUserId(),
                    customer.getCurrency(),
                    currentUser.userId(),
                    reference,
                    scope,
                    idempotencyKey,
                    requestHash);
        } catch (IdempotencyReplayException exception) {
            return replay(exception.getStoredResponse());
        } catch (BusinessException exception) {
            if (!isCashOperationFailure(exception.getErrorCode())) {
                throw exception;
            }
            try {
                transactionService.saveFailure(
                        request,
                        type,
                        customer.getCurrency(),
                        currentUser.userId(),
                        reference,
                        scope,
                        idempotencyKey,
                        requestHash,
                        exception.getErrorCode().name(),
                        exception.getMessage());
            } catch (IdempotencyReplayException replayException) {
                return replay(replayException.getStoredResponse());
            }
            throw exception;
        }
    }

    private CashOperationResult replay(IdempotencyRecord record) {
        if (record.responseStatus() == 422) {
            String code = record.responseBody().get("code").asText();
            String message = record.responseBody().get("message").asText();
            throw new BusinessException(ErrorCode.valueOf(code), message);
        }
        return new CashOperationResult(
                record.responseStatus(),
                objectMapper.treeToValue(record.responseBody(), CashOperationResponse.class));
    }

    private CashOperationResult replayOrThrow(
            BusinessException exception,
            String scope,
            String idempotencyKey,
            String requestHash) {
        var existing = idempotencyService.find(scope, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return replay(existing.orElseThrow());
        }
        throw exception;
    }

    private String hashAction(String action, long operationId) {
        if (operationId <= 0) {
            throw new NotFoundException("Cash operation not found");
        }
        return idempotencyService.hashRequest(new CashOperationActionHashRequest(action, operationId));
    }

    private boolean isCashOperationFailure(ErrorCode errorCode) {
        return errorCode == ErrorCode.INSUFFICIENT_FUNDS
                || errorCode == ErrorCode.ACCOUNT_FROZEN
                || errorCode == ErrorCode.ACCOUNT_CLOSED;
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null
                || idempotencyKey.length() < 8
                || idempotencyKey.length() > 64
                || idempotencyKey.isBlank()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key must be between 8 and 64 characters");
        }
    }

    private record CashOperationHashRequest(
            CashOperationType type,
            long accountId,
            BigDecimal amount) {
    }

    private record CashOperationActionHashRequest(String action, long operationId) {
    }
}

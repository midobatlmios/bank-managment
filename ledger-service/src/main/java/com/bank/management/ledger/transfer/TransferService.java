package com.bank.management.ledger.transfer;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.fraud.FraudCheckRequest;
import com.bank.management.ledger.fraud.FraudClient;
import com.bank.management.ledger.fraud.FraudUnavailableException;
import com.bank.management.ledger.idempotency.IdempotencyKeys;
import com.bank.management.ledger.idempotency.IdempotencyRecord;
import com.bank.management.ledger.idempotency.IdempotencyReplayException;
import com.bank.management.ledger.idempotency.IdempotencyService;
import com.bank.management.ledger.metrics.LedgerMetrics;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs a transfer step by step (DESIGN §8.5).
 *
 * <p>This class has <b>no</b> {@code @Transactional} on purpose: each step that needs the
 * database opens its own transaction in another bean. So no database transaction (and no
 * lock) is held during the fraud call, which goes over the network and may be slow.
 */
@Service
public class TransferService {
    /**
     * Failures that still create a FAILED transfer row (§8.5 step 7). Anything else
     * (a bug, a 503) is not stored, so the client can simply retry it.
     */
    static final Set<ErrorCode> BUSINESS_FAILURES = Set.of(
            ErrorCode.INSUFFICIENT_FUNDS,
            ErrorCode.DAILY_LIMIT_EXCEEDED,
            ErrorCode.ACCOUNT_FROZEN,
            ErrorCode.ACCOUNT_CLOSED);

    /** §8.5 step 5: with the fraud service down, amounts from here up are held, not sent. */
    static final BigDecimal UNCHECKED_LIMIT = new BigDecimal("2000.00");

    private final IdempotencyService idempotencyService;
    private final TransferPreCheckService preCheckService;
    private final TransferTransactionService transactionService;
    private final FraudClient fraudClient;
    private final ObjectMapper objectMapper;
    private final LedgerMetrics metrics;
    private final TransferLocking locking;
    private final int maxAttempts;
    private final Duration backoff;

    public TransferService(
            IdempotencyService idempotencyService,
            TransferPreCheckService preCheckService,
            TransferTransactionService transactionService,
            FraudClient fraudClient,
            ObjectMapper objectMapper,
            LedgerMetrics metrics,
            @Value("${banking.transfer.locking:pessimistic}") String locking,
            @Value("${banking.transfer.optimistic.max-attempts:5}") int maxAttempts,
            @Value("${banking.transfer.optimistic.backoff:10ms}") Duration backoff) {
        if (maxAttempts < 1 || maxAttempts > 20) {
            throw new IllegalArgumentException(
                    "banking.transfer.optimistic.max-attempts must be between 1 and 20, not " + maxAttempts);
        }
        if (backoff.isNegative() || backoff.compareTo(Duration.ofSeconds(1)) > 0) {
            throw new IllegalArgumentException(
                    "banking.transfer.optimistic.backoff must be between 0 and 1s, not " + backoff);
        }
        this.locking = TransferLocking.fromSetting(locking);
        this.maxAttempts = maxAttempts;
        this.backoff = backoff;
        this.idempotencyService = idempotencyService;
        this.preCheckService = preCheckService;
        this.transactionService = transactionService;
        this.fraudClient = fraudClient;
        this.objectMapper = objectMapper;
        this.metrics = metrics;
    }

    public TransferResult create(long userId, String idempotencyKey, TransferRequest request) {
        long startNanos = System.nanoTime();
        // Step 1 (the body was already checked by @Valid in the controller).
        IdempotencyKeys.requireValid(idempotencyKey);

        // Step 2: seen this key before? Same body → same answer; different body → 409.
        // This runs BEFORE the fraud call, so a retry never triggers a second fraud check (§5.1).
        String scope = "transfer:" + userId;
        String requestHash = idempotencyService.hashRequest(request);
        Optional<IdempotencyRecord> existing = idempotencyService.find(scope, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return replay(existing.get());
        }

        // Step 3: read-only checks (their 400/404/422 are not stored, see §5.1 point 4).
        CheckedTransfer checked = preCheckService.check(userId, request);

        // From here on a transfer row is saved (or a parallel twin's answer is returned), so this is
        // the point where we measure. A 503 or a bug escapes uncounted: no transfer exists for it.
        try {
            TransferResult result = createChecked(checked, scope, idempotencyKey, requestHash);
            metrics.transferFinished(result.body().status().name(), startNanos);
            return result;
        } catch (BusinessException failure) {
            if (failure.getErrorCode() == ErrorCode.TRANSFER_REJECTED) {
                metrics.transferFinished(TransferStatus.REJECTED.name(), startNanos);
            } else if (BUSINESS_FAILURES.contains(failure.getErrorCode())) {
                metrics.transferFinished(TransferStatus.FAILED.name(), startNanos);
            }
            throw failure;
        }
    }

    /** Steps 4 to 7, for a request that passed the read-only checks. */
    private TransferResult createChecked(
            CheckedTransfer checked, String scope, String idempotencyKey, String requestHash) {
        // Step 4.
        String reference = UUID.randomUUID().toString();
        Saved saved = new Saved(checked, reference, scope, idempotencyKey, requestHash);

        // Step 5: fraud pre-check, outside any transaction.
        FraudOutcome fraud = checkFraud(reference, checked);

        switch (fraud.decision()) {
            case UNCHECKED -> {
                // The fraud service is down. Big amounts wait; small ones go ahead, because
                // for them the cost of blocking every customer is worse than the risk.
                if (checked.amount().compareTo(UNCHECKED_LIMIT) >= 0) {
                    metrics.fraudFallback(LedgerMetrics.FALLBACK_HELD);
                    return saved.held(fraud, HoldReason.FRAUD_UNAVAILABLE);
                }
                metrics.fraudFallback(LedgerMetrics.FALLBACK_SENT);
            }
            case REVIEW -> {
                return saved.held(fraud, HoldReason.FRAUD_REVIEW);
            }
            case BLOCK -> {
                BusinessException rejection = new BusinessException(
                        ErrorCode.TRANSFER_REJECTED, "The transfer was rejected");
                TransferResult raceResult = saved.run(() -> {
                    transactionService.saveRejected(
                            checked, reference, fraud, rejection, scope, idempotencyKey, requestHash);
                    return null;
                });
                if (raceResult != null) {
                    return raceResult;
                }
                throw rejection;
            }
            case ALLOW -> {
                // Go on to the money transaction.
            }
        }

        try {
            // Step 6.
            return complete(checked, reference, fraud, scope, idempotencyKey, requestHash);
        } catch (IdempotencyReplayException raceLost) {
            // The same request ran in parallel and committed first. Ours rolled back.
            return replay(raceLost.getStoredResponse());
        } catch (BusinessException failure) {
            if (!BUSINESS_FAILURES.contains(failure.getErrorCode())) {
                throw failure;
            }
            // Step 7: the money transaction has already rolled back. Record the failure.
            TransferResult raceResult = saved.run(() -> {
                transactionService.saveFailure(
                        checked, reference, fraud, failure, scope, idempotencyKey, requestHash);
                return null;
            });
            if (raceResult != null) {
                return raceResult;
            }
            throw failure;
        }
    }

    /**
     * Step 6. Pessimistic mode: once, it waits for the locks instead. Optimistic mode (DESIGN §8.5,
     * task 6.7.3): a try that loses to another transaction on the same accounts (a version collision,
     * or a deadlock) has rolled back completely, so it runs again as a <b>new</b> transaction: same
     * reference, same fraud answer, same idempotency key. The fraud call is not repeated.
     *
     * <p>When every try lost: {@code 409 ACCOUNT_BUSY}. Nothing was stored, not even the idempotency
     * answer, so the client can send the same request again later.
     */
    private TransferResult complete(
            CheckedTransfer checked, String reference, FraudOutcome fraud,
            String scope, String idempotencyKey, String requestHash) {
        if (locking != TransferLocking.OPTIMISTIC) {
            return transactionService.complete(checked, reference, fraud, scope, idempotencyKey, requestHash);
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return transactionService.complete(checked, reference, fraud, scope, idempotencyKey, requestHash);
            } catch (ConcurrencyFailureException collision) {
                if (attempt >= maxAttempts) {
                    metrics.transferCollision(LedgerMetrics.COLLISION_GAVE_UP);
                    throw new BusinessException(
                            ErrorCode.ACCOUNT_BUSY, "The account is busy with other transfers, please try again");
                }
                metrics.transferCollision(LedgerMetrics.COLLISION_RETRIED);
                pauseBeforeTry(attempt + 1);
            }
        }
    }

    /**
     * Random, so that two transfers that just collided don't try again at the same moment and collide
     * again; growing, so a busy account gets more room each time. Before try n: 0 to backoff x 2^(n-2).
     */
    private void pauseBeforeTry(int attempt) {
        long maxMillis = backoff.toMillis() << (attempt - 2);
        if (maxMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(maxMillis + 1));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.ACCOUNT_BUSY, "Interrupted while waiting to try again");
        }
    }

    /** UNCHECKED means "the fraud service could not answer"; it never comes from the service itself. */
    private FraudOutcome checkFraud(String reference, CheckedTransfer checked) {
        long startNanos = System.nanoTime();
        FraudOutcome outcome;
        try {
            outcome = FraudOutcome.of(fraudClient.check(new FraudCheckRequest(
                    reference,
                    checked.userId(),
                    checked.sourceAccountId(),
                    checked.destinationAccountId(),
                    checked.amount())));
        } catch (FraudUnavailableException unavailable) {
            outcome = FraudOutcome.unchecked();
        }
        // Timed here, not in the HTTP client: the time the customer waits is what matters, and an
        // open circuit breaker (an instant "unavailable") belongs in it too.
        metrics.fraudCheckFinished(outcome.decision().name(), startNanos);
        return outcome;
    }

    /** Give back exactly what the first request got: the same 2xx body, or the same error. */
    private TransferResult replay(IdempotencyRecord record) {
        if (record.responseStatus() >= 400) {
            throw new BusinessException(
                    ErrorCode.valueOf(record.responseBody().get("code").asText()),
                    record.responseBody().get("message").asText());
        }
        return new TransferResult(
                record.responseStatus(),
                objectMapper.treeToValue(record.responseBody(), TransferResponse.class));
    }

    /**
     * The values every "save this outcome" call needs, plus the shared rule: if the same
     * request already saved its outcome in parallel, return that one instead.
     */
    private final class Saved {
        private final CheckedTransfer checked;
        private final String reference;
        private final String scope;
        private final String idempotencyKey;
        private final String requestHash;

        private Saved(
                CheckedTransfer checked,
                String reference,
                String scope,
                String idempotencyKey,
                String requestHash) {
            this.checked = checked;
            this.reference = reference;
            this.scope = scope;
            this.idempotencyKey = idempotencyKey;
            this.requestHash = requestHash;
        }

        TransferResult held(FraudOutcome fraud, HoldReason holdReason) {
            return run(() -> transactionService.saveHeld(
                    checked, reference, fraud, holdReason, scope, idempotencyKey, requestHash));
        }

        /** Runs a save; if a parallel twin won the race, returns (or throws) its stored answer. */
        TransferResult run(Supplier<TransferResult> save) {
            try {
                return save.get();
            } catch (IdempotencyReplayException raceLost) {
                return replay(raceLost.getStoredResponse());
            }
        }
    }
}

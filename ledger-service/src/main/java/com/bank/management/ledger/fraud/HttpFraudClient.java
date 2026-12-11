package com.bank.management.ledger.fraud;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClientException;

/**
 * Asks fraud-service, through a circuit breaker (DESIGN §8.5 step 5, task 5.7).
 *
 * <p><b>Never fails the transfer itself.</b> Without a clear answer (too slow, error status, broken
 * connection, unreadable body) it throws {@link FraudUnavailableException}, and {@code TransferService}
 * applies the fail policy: under 2,000 the money goes as UNCHECKED, from 2,000 it waits ON_HOLD. That is
 * the opposite of the auth client, which fails closed (503): a transfer can't wait for a person to try
 * again later the way opening an account can.
 *
 * <p><b>No retry, on purpose.</b> The customer is waiting for the answer. A retry after an 800 ms
 * timeout would make them wait 1.6 s, and a fraud-service that is slow once is usually slow twice. A
 * held transfer is checked again later anyway (recheck job, task 5.9).
 *
 * <p><b>Why the circuit breaker:</b> when fraud-service is down, every transfer would still wait the full
 * 800 ms before going on. After several failures the breaker "opens" and answers "unavailable" at once,
 * then lets a few test calls through to see if fraud is back.
 */
final class HttpFraudClient implements FraudClient {
    private static final Logger log = LoggerFactory.getLogger(HttpFraudClient.class);

    private final FraudApi fraudApi;
    private final CircuitBreaker circuitBreaker;

    HttpFraudClient(FraudApi fraudApi, CircuitBreaker circuitBreaker) {
        this.fraudApi = fraudApi;
        this.circuitBreaker = circuitBreaker;
    }

    @Override
    public FraudCheckResponse check(FraudCheckRequest request) {
        try {
            return circuitBreaker.executeSupplier(() -> call(request));
        } catch (CallNotPermittedException exception) {
            log.warn("fraud-service not called for transfer {}: the circuit breaker is open",
                    request.transferReference());
            throw new FraudUnavailableException("The fraud circuit breaker is open", exception);
        } catch (RuntimeException exception) {
            // Every kind of failure, not only RestClientException: whatever goes wrong here, the
            // transfer must get the fail policy, never a 500. 401 means our service key is wrong.
            log.error("fraud-service gave no usable answer for transfer {}; the fail policy decides",
                    request.transferReference(), exception);
            throw new FraudUnavailableException("fraud-service gave no usable answer", exception);
        }
    }

    private FraudCheckResponse call(FraudCheckRequest request) {
        FraudCheckResponse answer = fraudApi.check(request);
        // The score is saved in transfers.fraud_score: a strange one would fail later, inside the
        // money transaction. Better to treat it now as "no usable answer".
        if (answer == null || answer.score() < 0 || answer.score() > 100) {
            throw new RestClientException("fraud-service returned an unusable answer: " + answer);
        }
        return answer;
    }
}

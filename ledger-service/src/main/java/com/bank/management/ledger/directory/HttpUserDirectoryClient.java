package com.bank.management.ledger.directory;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

/**
 * Asks auth-service, through a circuit breaker.
 *
 * <p><b>Fail closed</b>: without a clear answer (timeout, error, strange body) the account is not
 * opened and the caller gets 503. Opening an account can wait; opening one for an unverified person
 * can't be allowed.
 *
 * <p><b>Why a circuit breaker on top of the timeout</b>: when auth-service is down, every request
 * would still wait for the full timeout and keep a thread busy. After several failures the breaker
 * "opens" and answers 503 at once, then lets a few test calls through to see if auth is back.
 */
final class HttpUserDirectoryClient implements UserDirectoryClient {
    private static final Logger log = LoggerFactory.getLogger(HttpUserDirectoryClient.class);

    private final AuthUserApi authUserApi;
    private final CircuitBreaker circuitBreaker;

    HttpUserDirectoryClient(AuthUserApi authUserApi, CircuitBreaker circuitBreaker) {
        this.authUserApi = authUserApi;
        this.circuitBreaker = circuitBreaker;
    }

    @Override
    public UserDirectorySummary getSummary(long userId) {
        try {
            return circuitBreaker.executeSupplier(() -> call(userId));
        } catch (CallNotPermittedException e) {
            log.warn("auth-service not called: the circuit breaker is open");
            throw unavailable();
        } catch (RestClientException e) {
            // Includes 401: then our service key is wrong, which is our problem, not the user's.
            log.error("auth-service gave no usable answer for a user summary", e);
            throw unavailable();
        }
    }

    private UserDirectorySummary call(long userId) {
        UserDirectorySummary summary;
        try {
            summary = authUserApi.getSummary(userId);
        } catch (HttpClientErrorException.NotFound e) {
            // A real answer, so the breaker counts it as a success (see AuthClientConfiguration).
            throw new NotFoundException("User not found");
        }
        if (summary == null || summary.id() != userId || summary.displayName() == null
                || summary.status() == null || summary.kycStatus() == null) {
            throw new RestClientException("auth-service returned an incomplete user summary");
        }
        return summary;
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                "The user can't be checked right now. Please try again later");
    }
}

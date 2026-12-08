package com.bank.management.gateway;

import com.bank.management.common.core.error.ErrorCode;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Errors of the gateway itself. An error <i>answer</i> from a service is not an exception here: it
 * passes through unchanged.
 *
 * <p>{@code @Order(-2)}: before Spring Boot's own handler (-1), which has another JSON shape.
 */
@Component
@Order(-2)
class GatewayExceptionHandler implements ErrorWebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GatewayExceptionHandler.class);

    private final ErrorResponses errorResponses;

    GatewayExceptionHandler(ErrorResponses errorResponses) {
        this.errorResponses = errorResponses;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable exception) {
        if (exchange.getResponse().isCommitted()) {
            // The answer is already on its way: too late to change it, the connection is closed.
            return Mono.error(exception);
        }
        if (exception instanceof ResponseStatusException status && status.getStatusCode().is4xxClientError()) {
            return status.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)
                    ? errorResponses.write(exchange, ErrorCode.NOT_FOUND, "Resource not found")
                    : errorResponses.write(exchange, ErrorCode.VALIDATION_FAILED, "The request is not valid");
        }
        if (isUnavailable(exception)) {
            log.error("[{}] {} {}: no answer: {}", CorrelationIdWebFilter.idOf(exchange),
                    exchange.getRequest().getMethod(), exchange.getRequest().getPath(), exception.toString());
            return errorResponses.write(exchange, ErrorCode.SERVICE_UNAVAILABLE,
                    "The service is temporarily unavailable");
        }
        log.error("[{}] Unexpected gateway error", CorrelationIdWebFilter.idOf(exchange), exception);
        return errorResponses.write(exchange, ErrorCode.INTERNAL_ERROR, "An unexpected error occurred");
    }

    /**
     * The service is down (IOException: refused or broken connection), too slow (the gateway's 504),
     * or the public key can't be downloaded, so no token can be checked. For that last one the reactive
     * decoder throws an IllegalStateException; only its cause (our WebClient failed) tells what happened.
     */
    private static boolean isUnavailable(Throwable exception) {
        return exception instanceof IOException
                || exception instanceof AuthenticationServiceException
                || exception.getCause() instanceof WebClientException
                || exception instanceof ResponseStatusException status
                        && (status.getStatusCode().isSameCodeAs(HttpStatus.GATEWAY_TIMEOUT)
                        || status.getStatusCode().isSameCodeAs(HttpStatus.SERVICE_UNAVAILABLE));
    }
}

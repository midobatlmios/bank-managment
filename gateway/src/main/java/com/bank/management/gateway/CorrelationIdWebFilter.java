package com.bank.management.gateway;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Gives every request one {@code X-Correlation-Id}, passes it to the service and returns it to the
 * client, so one click can be followed through all the logs (DESIGN §12). The reactive twin of
 * common-web's CorrelationIdFilter, with the same rule for which ids are accepted.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class CorrelationIdWebFilter implements WebFilter {
    static final String HEADER_NAME = "X-Correlation-Id";
    private static final String ATTRIBUTE_NAME = CorrelationIdWebFilter.class.getName() + ".id";

    /** No spaces or line breaks: the id ends up in log lines. */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String supplied = exchange.getRequest().getHeaders().getFirst(HEADER_NAME);
        String id = supplied != null && VALID.matcher(supplied).matches() ? supplied : UUID.randomUUID().toString();

        exchange.getAttributes().put(ATTRIBUTE_NAME, id);
        // Just before sending, not now: the service returns the header too, and the gateway would
        // add that one to ours. "set" here leaves exactly one.
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER_NAME, id);
            return Mono.empty();
        });
        return chain.filter(exchange.mutate()
                .request(request -> request.headers(headers -> headers.set(HEADER_NAME, id)))
                .build());
    }

    static String idOf(ServerWebExchange exchange) {
        return exchange.getAttributeOrDefault(ATTRIBUTE_NAME, "unknown");
    }
}

package com.bank.management.gateway;

import com.bank.management.common.core.error.ErrorCode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import java.net.InetSocketAddress;
import java.security.Principal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * Rate limits (DESIGN §6.4), checked before the request reaches a service:
 *
 * <ul>
 *   <li><b>Login, per IP address.</b> auth-service locks one account after 5 wrong passwords. That
 *       doesn't stop someone who tries one password on thousands of accounts, or who locks
 *       everybody out on purpose.</li>
 *   <li><b>Account lookup, per user.</b> It shows the owner's name for an account number, so without a
 *       limit one customer could try numbers and collect names.</li>
 * </ul>
 *
 * <p>How it works (token bucket): each caller has a bucket with 20 tokens, a request takes one, and
 * an empty bucket means 429. After a minute the bucket is full again. The buckets are in memory, so
 * they are per gateway instance and gone after a restart (accepted in v1).
 */
@Component
class RateLimitFilter implements GlobalFilter, Ordered {
    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final Duration PERIOD = Duration.ofMinutes(1);

    private final List<Limit> limits;
    private final ErrorResponses errorResponses;

    @Autowired
    RateLimitFilter(
            @Value("${banking.rate-limit.login-per-minute}") int loginPerMinute,
            @Value("${banking.rate-limit.lookup-per-minute}") int lookupPerMinute,
            ErrorResponses errorResponses) {
        this(loginPerMinute, lookupPerMinute, errorResponses, TimeMeter.SYSTEM_MILLISECONDS);
    }

    /** For tests: a clock they can move. */
    RateLimitFilter(int loginPerMinute, int lookupPerMinute, ErrorResponses errorResponses, TimeMeter clock) {
        // Any HTTP method: Spring also answers HEAD on a GET endpoint, which would be a way around.
        this.limits = List.of(
                new Limit("/auth/login", loginPerMinute, RateLimitFilter::ipAddress, clock),
                new Limit("/api/accounts/lookup", lookupPerMinute, RateLimitFilter::userId, clock));
        this.errorResponses = errorResponses;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        for (Limit limit : limits) {
            if (limit.appliesTo(exchange)) {
                return limit.caller.apply(exchange).flatMap(caller -> {
                    ConsumptionProbe probe = limit.bucketOf(caller).tryConsumeAndReturnRemaining(1);
                    return probe.isConsumed() ? chain.filter(exchange) : refuse(exchange, limit, probe);
                });
            }
        }
        return chain.filter(exchange);
    }

    /** Before the filters that send the request to the service. */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    private Mono<Void> refuse(ServerWebExchange exchange, Limit limit, ConsumptionProbe probe) {
        log.warn("[{}] Rate limit reached on {}", CorrelationIdWebFilter.idOf(exchange), limit.pattern);
        // Rounded up: "0 seconds" would invite the client to try again too early.
        long seconds = TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill() + 999_999_999L);
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
        return errorResponses.write(exchange, ErrorCode.RATE_LIMITED, "Too many requests. Please try again later");
    }

    /**
     * The address of the real connection. Never {@code X-Forwarded-For}: the client writes that
     * header, so an attacker would just send a new "address" with every try. (Behind a load
     * balancer this must change: then only the balancer's own value can be trusted.)
     */
    private static Mono<String> ipAddress(ServerWebExchange exchange) {
        InetSocketAddress address = exchange.getRequest().getRemoteAddress();
        return Mono.just(address == null ? "unknown" : address.getAddress().getHostAddress());
    }

    /** The {@code sub} of the token, already checked by Spring Security. */
    private static Mono<String> userId(ServerWebExchange exchange) {
        return exchange.getPrincipal().map(Principal::getName).defaultIfEmpty("anonymous");
    }

    /** One limited path and the buckets of everybody who called it recently. */
    private static final class Limit {
        private final PathPattern pattern;
        private final int perMinute;
        private final Function<ServerWebExchange, Mono<String>> caller;
        private final TimeMeter clock;

        /**
         * A cache, not a plain map, which would keep a bucket for every address ever seen. A bucket
         * unused for 2 minutes is full again anyway, so forgetting it changes nothing.
         */
        private final Cache<String, Bucket> buckets = Caffeine.newBuilder()
                .expireAfterAccess(PERIOD.multipliedBy(2))
                .maximumSize(100_000)
                .build();

        Limit(String path, int perMinute, Function<ServerWebExchange, Mono<String>> caller, TimeMeter clock) {
            this.pattern = PathPatternParser.defaultInstance.parse(path);
            this.perMinute = perMinute;
            this.caller = caller;
            this.clock = clock;
        }

        /** A PathPattern, not String.equals: it also recognises {@code /auth/%6Cogin}, as the service does. */
        boolean appliesTo(ServerWebExchange exchange) {
            return pattern.matches(exchange.getRequest().getPath().pathWithinApplication());
        }

        Bucket bucketOf(String key) {
            return buckets.get(key, ignored -> Bucket.builder()
                    .addLimit(limit -> limit.capacity(perMinute).refillIntervally(perMinute, PERIOD))
                    .withCustomTimePrecision(clock)
                    .build());
        }
    }
}

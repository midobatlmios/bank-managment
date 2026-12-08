package com.bank.management.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.bucket4j.TimeMeter;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/** Task 3.13: who shares a bucket with whom, and when it fills up again. With a clock we can move. */
class RateLimitFilterTest {
    private static final String LOGIN = "/auth/login";
    private static final String LOOKUP = "/api/accounts/lookup?number=1";

    private final AtomicLong now = new AtomicLong();
    private final RateLimitFilter filter =
            new RateLimitFilter(20, 20, new ErrorResponses(new JsonMapper()), new TimeMeter() {
                @Override
                public long currentTimeNanos() {
                    return now.get();
                }

                @Override
                public boolean isWallClockBased() {
                    return false;
                }
            });

    @Test
    void the21stLoginFromOneAddressIsRefusedUntilAMinuteHasPassed() {
        for (int i = 1; i <= 20; i++) {
            assertThat(login("10.0.0.1").passed()).as("login %d", i).isTrue();
        }
        advance(Duration.ofSeconds(45));

        Result refused = login("10.0.0.1");
        assertThat(refused.passed()).isFalse();
        assertThat(refused.status()).isEqualTo(429);
        assertThat(refused.retryAfter()).isEqualTo("15");

        advance(Duration.ofSeconds(15));
        assertThat(login("10.0.0.1").passed()).isTrue();
    }

    @Test
    void anotherAddressHasItsOwnLimit() {
        useUpLogins("10.0.0.1");

        assertThat(login("10.0.0.2").passed()).isTrue();
    }

    /** Otherwise a new made-up address in each request would be a way around the limit. */
    @Test
    void aMadeUpForwardedAddressDoesNotHelp() {
        useUpLogins("10.0.0.1");

        assertThat(call(MockServerHttpRequest.post(LOGIN)
                .header("X-Forwarded-For", "1.2.3.4")
                .header("Forwarded", "for=1.2.3.4")
                .remoteAddress(new InetSocketAddress("10.0.0.1", 5000)).build(), null).passed()).isFalse();
    }

    /** %6C is "l". auth-service decodes it and would handle the login, so it must count too. */
    @Test
    void anEncodedPathDoesNotHelp() {
        useUpLogins("10.0.0.1");

        assertThat(call(MockServerHttpRequest.method(HttpMethod.POST, URI.create("/auth/%6Cogin"))
                .remoteAddress(new InetSocketAddress("10.0.0.1", 5000)).build(), null).passed()).isFalse();
    }

    @Test
    void lookupIsLimitedPerUserNotPerAddress() {
        for (int i = 1; i <= 20; i++) {
            assertThat(lookup(HttpMethod.GET, "15", "10.0.0." + i).passed()).as("lookup %d", i).isTrue();
        }

        assertThat(lookup(HttpMethod.GET, "15", "10.0.0.99").status()).isEqualTo(429);
        assertThat(lookup(HttpMethod.GET, "16", "10.0.0.1").passed()).isTrue();
    }

    /** HEAD runs the same lookup; its status alone says whether the account exists. */
    @Test
    void headCountsAsALookupToo() {
        for (int i = 0; i < 20; i++) {
            lookup(HttpMethod.HEAD, "15", "10.0.0.1");
        }

        assertThat(lookup(HttpMethod.GET, "15", "10.0.0.1").passed()).isFalse();
    }

    @Test
    void otherPathsAreNotLimited() {
        for (int i = 0; i < 50; i++) {
            assertThat(call(MockServerHttpRequest.get("/api/accounts/my")
                    .remoteAddress(new InetSocketAddress("10.0.0.1", 5000)).build(), "15").passed()).isTrue();
        }
    }

    private record Result(boolean passed, int status, String retryAfter) {
    }

    private void useUpLogins(String address) {
        for (int i = 0; i < 20; i++) {
            login(address);
        }
        assertThat(login(address).passed()).isFalse();
    }

    private Result login(String address) {
        return call(MockServerHttpRequest.post(LOGIN)
                .remoteAddress(new InetSocketAddress(address, 5000)).build(), null);
    }

    private Result lookup(HttpMethod method, String userId, String address) {
        return call(MockServerHttpRequest.method(method, LOOKUP)
                .remoteAddress(new InetSocketAddress(address, 5000)).build(), userId);
    }

    private Result call(MockServerHttpRequest request, String userId) {
        ServerWebExchange exchange = MockServerWebExchange.from(request);
        if (userId != null) {
            exchange = exchange.mutate().principal(Mono.just(() -> userId)).build();
        }
        boolean[] passed = new boolean[1];
        filter.filter(exchange, ignored -> Mono.fromRunnable(() -> passed[0] = true)).block();
        var status = exchange.getResponse().getStatusCode();
        return new Result(passed[0], status == null ? 200 : status.value(),
                exchange.getResponse().getHeaders().getFirst("Retry-After"));
    }

    private void advance(Duration duration) {
        now.addAndGet(duration.toNanos());
    }
}

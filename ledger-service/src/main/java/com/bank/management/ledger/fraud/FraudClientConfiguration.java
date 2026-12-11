package com.bank.management.ledger.fraud;

import com.bank.management.common.web.security.ServiceCallInterceptor;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;

/**
 * Builds the client for fraud-service: timeouts, service key, circuit breaker (DESIGN §8.5 step 5).
 * Same construction as the auth client ({@code AuthClientConfiguration}, task 3.11).
 *
 * <p>Used in every profile, {@code dev} too: the always-ALLOW stub of phase 1 is gone. Without
 * fraud-service running, small transfers go as UNCHECKED and big ones wait ON_HOLD, exactly as in
 * production. Tests use {@code TestFraudClient}, which wins because it is {@code @Primary}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FraudClientProperties.class)
public class FraudClientConfiguration {
    static final String SERVICE_NAME = "ledger-service";

    @Bean
    FraudClient httpFraudClient(RestClient.Builder builder, FraudClientProperties properties) {
        return create(builder, properties, newCircuitBreaker());
    }

    static FraudClient create(RestClient.Builder builder, FraudClientProperties properties,
            CircuitBreaker circuitBreaker) {
        // The timeouts sit in the HTTP client itself, as for auth: Resilience4j's TimeLimiter would
        // need a second thread per call, and the correlation id (kept per thread) would get lost.
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        RestClient restClient = builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .requestInterceptor(new ServiceCallInterceptor(SERVICE_NAME, properties.serviceKey()))
                .build();
        FraudApi api = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(FraudApi.class);
        return new HttpFraudClient(api, circuitBreaker);
    }

    /**
     * Looks at the last 10 calls. With at least 5 calls and half of them failed, it opens for 10
     * seconds; then 2 test calls decide whether it closes again. Every failure counts: fraud has no
     * "normal" error answer, unlike auth's "user not found".
     */
    static CircuitBreaker newCircuitBreaker() {
        return CircuitBreaker.of("fraud-service", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(2)
                .build());
    }
}

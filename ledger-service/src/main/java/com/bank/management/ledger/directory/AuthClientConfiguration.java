package com.bank.management.ledger.directory;

import com.bank.management.common.core.error.NotFoundException;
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

/** Builds the client for auth-service: timeouts, service key, circuit breaker (DESIGN §3, §6.2). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthClientProperties.class)
class AuthClientConfiguration {
    static final String SERVICE_NAME = "ledger-service";

    @Bean
    UserDirectoryClient httpUserDirectoryClient(RestClient.Builder builder, AuthClientProperties properties) {
        return create(builder, properties, newCircuitBreaker());
    }

    static UserDirectoryClient create(
            RestClient.Builder builder, AuthClientProperties properties, CircuitBreaker circuitBreaker) {
        // The timeouts sit in the HTTP client itself. Resilience4j's TimeLimiter would need a second
        // thread for each call, and the correlation id (kept per thread) would get lost there.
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
        AuthUserApi api = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(AuthUserApi.class);
        return new HttpUserDirectoryClient(api, circuitBreaker);
    }

    /**
     * Looks at the last 10 calls. With at least 5 calls and half of them failed, it opens for 10
     * seconds; then 2 test calls decide whether it closes again.
     */
    static CircuitBreaker newCircuitBreaker() {
        return CircuitBreaker.of("auth-service", CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(2)
                // "This user doesn't exist" means auth-service works fine.
                .recordException(exception -> !(exception instanceof NotFoundException))
                .build());
    }
}

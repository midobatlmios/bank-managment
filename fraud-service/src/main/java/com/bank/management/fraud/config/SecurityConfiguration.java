package com.bank.management.fraud.config;

import com.bank.management.common.web.security.JwtCurrentUserConverter;
import com.bank.management.common.web.security.SecurityErrorResponses;
import com.bank.management.common.web.security.ServiceKeyFilter;
import com.bank.management.common.web.security.ServiceKeyProperties;
import java.time.Duration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwkSetUriJwtDecoderBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Who may call fraud-service (DESIGN §6.1). The same setup as ledger-service: each call carries
 * an access token, checked here with auth-service's public key. Deny by default.
 *
 * <p>{@code /api/**} needs at least one role. A {@code pwdChange} token (temporary password) has none,
 * so it gets 403. Each endpoint narrows it further (tasks 5.5, 5.6).
 * Anything under {@code /api/} not listed here is open to every role: add new paths here.
 *
 * <p>{@code /internal/**} (the ledger's pre-check) has its own chain with a service key (DESIGN §6.2):
 * an access token, even an admin's, opens nothing there, and the service key opens nothing else.
 *
 * <p>Stateless and no CSRF: the token is sent on purpose with each request; there is no session
 * cookie a foreign site could abuse.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ServiceKeyProperties.class)
public class SecurityConfiguration {

    /** {@code @Order(1)}: tried before the main chain, which would accept any path. */
    @Bean
    @Order(1)
    SecurityFilterChain internalSecurityFilterChain(
            HttpSecurity http, ObjectMapper objectMapper, ServiceKeyProperties serviceKeys) throws Exception {
        AuthenticationEntryPoint unauthorized = SecurityErrorResponses.authenticationEntryPoint(objectMapper);
        return http
                .securityMatcher("/internal/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .addFilterBefore(new ServiceKeyFilter(serviceKeys, unauthorized), AuthorizationFilter.class)
                .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(unauthorized))
                .build();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        AuthenticationEntryPoint unauthorized = SecurityErrorResponses.authenticationEntryPoint(objectMapper);
        AccessDeniedHandler forbidden = SecurityErrorResponses.accessDeniedHandler(objectMapper);
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/swagger-ui/**", "/v3/api-docs/**")
                        .permitAll()
                        // Alerts (DESIGN §9, §6.3). The more precise rules come first: Spring uses the
                        // first one that matches. A customer answers and lists only their own (the
                        // service checks "own"); staff see and work on all of them.
                        .requestMatchers(HttpMethod.GET, "/api/fraud/alerts/my")
                        .hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.PUT, "/api/fraud/alerts/*/customer-response")
                        .hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.PUT, "/api/fraud/alerts/*/assign")
                        .hasRole("ADMIN")
                        .requestMatchers("/api/fraud/alerts", "/api/fraud/alerts/**")
                        .hasAnyRole("EMPLOYEE", "ADMIN")
                        // Rules and stats (task 5.6): admins only, reading included. The rules show
                        // exactly which transfers get a second look; staff don't need that to review.
                        .requestMatchers("/api/fraud/rules", "/api/fraud/rules/**", "/api/fraud/stats")
                        .hasRole("ADMIN")
                        .requestMatchers("/api/**")
                        .hasAnyRole("CUSTOMER", "EMPLOYEE", "ADMIN")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new JwtCurrentUserConverter()))
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden)
                        .withObjectPostProcessor(serviceUnavailableWhenKeysCannotBeFetched(objectMapper)))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden))
                .build();
    }

    /**
     * Short timeouts for fetching auth's public key. The key is cached, so this call is rare, but
     * if auth-service hangs, requests must fail quickly instead of piling up here.
     *
     * <p>RestTemplate is deprecated, but Spring Security 7.2's builder accepts nothing newer here.
     */
    @Bean
    @SuppressWarnings("removal")
    JwkSetUriJwtDecoderBuilderCustomizer jwksTimeouts() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(2));
        requestFactory.setReadTimeout(Duration.ofSeconds(2));
        return builder -> builder.restOperations(new RestTemplate(requestFactory));
    }

    /**
     * If the key can't be fetched, the token may be perfectly fine: we just can't tell. Spring
     * rethrows that error by default, which doesn't give the standard body. There is no DSL
     * method for this handler, so it's set on the filter while Spring builds it.
     */
    private static ObjectPostProcessor<BearerTokenAuthenticationFilter> serviceUnavailableWhenKeysCannotBeFetched(
            ObjectMapper objectMapper) {
        return new ObjectPostProcessor<>() {
            @Override
            public <O extends BearerTokenAuthenticationFilter> O postProcess(O filter) {
                filter.setAuthenticationFailureHandler(
                        SecurityErrorResponses.authenticationFailureHandler(objectMapper));
                return filter;
            }
        };
    }
}

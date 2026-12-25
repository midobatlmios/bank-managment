package com.bank.management.ledger.config;

import com.bank.management.common.web.security.JwtCurrentUserConverter;
import com.bank.management.common.web.security.SecurityErrorResponses;
import java.time.Duration;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.JwkSetUriJwtDecoderBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The ledger is an OAuth2 resource server (DESIGN §6.1): every call carries an access token made
 * by auth-service, and the ledger checks it <b>itself</b> with auth's public key. It doesn't ask
 * auth-service about each request, and it trusts no "user id" header from anyone.
 *
 * <p>Two checks, one after the other:
 * <ol>
 *   <li>Here: {@code /api/**} needs a valid token with at least one role. A {@code pwdChange} token
 *       (temporary password) has none, so it gets 403 on every endpoint, also on those that
 *       accept any logged-in user.</li>
 *   <li>{@code @PreAuthorize} on each controller method: the exact role.</li>
 * </ol>
 *
 * <p>Stateless and no CSRF: the token is sent on purpose with each request; there is no session
 * cookie a foreign site could abuse.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class SecurityConfiguration {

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
                        // Metrics show load and timings of the whole bank: for the admin only.
                        .requestMatchers("/actuator/metrics", "/actuator/metrics/**")
                        .hasRole("ADMIN")
                        // Only the product list is public. Without the GET, POST /api/products
                        // was "permitted" here too, so an anonymous caller reached @PreAuthorize
                        // and got 403 instead of 401 (found by EndpointRoleMatrixTest).
                        // The list with inactive products is for the admin. @PreAuthorize on the
                        // controller already refuses others; this line, asked first, makes an
                        // anonymous caller get 401 ("log in") instead of 403.
                        .requestMatchers(request -> "GET".equals(request.getMethod())
                                && "/api/products".equals(request.getRequestURI())
                                && "true".equals(request.getParameter("includeInactive")))
                        .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/products")
                        .permitAll()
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
     * if auth-service hangs, requests must fail quickly instead of piling up in the ledger.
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

package com.bank.management.gateway;

import com.bank.management.common.core.error.ErrorCode;
import io.netty.channel.ChannelOption;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.reactive.JwkSetUriReactiveJwtDecoderBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.PathPatternParserServerWebExchangeMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

/**
 * Who gets past the gateway: the public endpoints, and everybody with a valid access token
 * (DESIGN §6.1). Roles are not checked here; each service knows its own rules.
 *
 * <p>Why check the token here <i>and</i> in the services: the gateway stops bad requests early, and
 * the services stay safe if someone reaches them without the gateway.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
class SecurityConfiguration {

    /**
     * {@code /internal/**} is only for calls between services (§6.2). 404 for everybody, with or without
     * a token: from outside, these paths simply don't exist. There is no route for them either; this
     * chain keeps them closed even if someone adds a too wide route later.
     */
    @Bean
    @Order(1)
    SecurityWebFilterChain internalIsClosed(ServerHttpSecurity http, ErrorResponses errors) {
        return http
                .securityMatcher(new PathPatternParserServerWebExchangeMatcher("/internal/**"))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(authorize -> authorize.anyExchange().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((exchange, exception) ->
                                errors.write(exchange, ErrorCode.NOT_FOUND, "Resource not found"))
                        .accessDeniedHandler((exchange, exception) ->
                                errors.write(exchange, ErrorCode.NOT_FOUND, "Resource not found")))
                .build();
    }

    @Bean
    @Order(2)
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ErrorResponses errors) {
        ServerAuthenticationEntryPoint unauthorized = unauthorized(errors);
        return http
                // Uses the CorsConfigurationSource below, before the token check: a browser's
                // preflight (OPTIONS) request never carries a token.
                .cors(Customizer.withDefaults())
                // No session cookie to abuse. The refresh cookie is SameSite=Strict.
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(authorize -> authorize
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/.well-known/jwks.json", "/api/products")
                        .permitAll()
                        // The live stream: a browser's EventSource can't send a token. The one-time ticket
                        // in the URL replaces it, and notification-service checks it (DESIGN §10).
                        .pathMatchers(HttpMethod.GET, "/api/notifications/stream")
                        .permitAll()
                        // The same list as in auth-service.
                        .pathMatchers(HttpMethod.POST, "/auth/signup", "/auth/login", "/auth/refresh", "/auth/logout",
                                "/auth/forgot-password", "/auth/reset-password")
                        .permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(unauthorized))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((exchange, exception) -> errors.write(exchange, ErrorCode.FORBIDDEN,
                                "You do not have permission to perform this action")))
                .build();
    }

    /**
     * CORS: a browser lets a page read our answers only if we name that page's origin. We name exactly
     * one, never "*": credentials are on, because the refresh token travels in a cookie.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(@Value("${banking.cors.allowed-origin}") String allowedOrigin) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of(allowedOrigin));
        cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        cors.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "Idempotency-Key", CorrelationIdWebFilter.HEADER_NAME));
        // Content-Disposition carries the file name of the CSV statement, Retry-After comes with a 429.
        cors.setExposedHeaders(List.of(
                CorrelationIdWebFilter.HEADER_NAME, "Content-Disposition", HttpHeaders.RETRY_AFTER));
        cors.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    /** Like in the ledger: if auth-service hangs, fail after 2 seconds instead of piling up requests. */
    @Bean
    JwkSetUriReactiveJwtDecoderBuilderCustomizer jwksTimeouts() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 2_000)
                .responseTimeout(Duration.ofSeconds(2));
        WebClient webClient = WebClient.builder().clientConnector(new ReactorClientHttpConnector(httpClient)).build();
        return builder -> builder.webClient(webClient);
    }

    /** TOKEN_EXPIRED tells the frontend that a refresh will fix it. Same codes as in the services. */
    private static ServerAuthenticationEntryPoint unauthorized(ErrorResponses errors) {
        return (exchange, exception) -> {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause.getMessage() != null && cause.getMessage().contains("Jwt expired")) {
                    return errors.write(exchange, ErrorCode.TOKEN_EXPIRED, "The access token has expired");
                }
            }
            return errors.write(exchange, ErrorCode.UNAUTHORIZED, "Authentication is required");
        };
    }
}

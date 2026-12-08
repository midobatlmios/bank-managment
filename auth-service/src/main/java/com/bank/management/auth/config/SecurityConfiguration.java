package com.bank.management.auth.config;

import com.bank.management.common.web.security.JwtCurrentUserConverter;
import com.bank.management.common.web.security.SecurityErrorResponses;
import com.bank.management.common.web.security.ServiceKeyFilter;
import com.bank.management.common.web.security.ServiceKeyProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Who may call what in auth-service. Deny by default: anything not listed here needs a token.
 *
 * <ul>
 *   <li><b>Public</b>: health, API docs, the JWKS, and the cookie-based auth endpoints (signup,
 *       login, refresh, logout). There's no access token yet, or it has expired.</li>
 *   <li><b>{@code /api/**}</b>: a valid access token (signature and expiry checked with our own
 *       public key) <b>and</b> the right role: any role for {@code /api/users/me}, EMPLOYEE or ADMIN
 *       for the staff endpoints, ADMIN for role/lock/unlock/staff creation (DESIGN §7). A {@code pwdChange} token has no roles
 *       (see {@link JwtCurrentUserConverter}), so it gets 403 here: the user must change their
 *       temporary password first.</li>
 *   <li><b>{@code /internal/**}</b>: other services only, with a service key (DESIGN §6.2). It has
 *       its own chain, so an access token, even an admin's, opens nothing there, and a service
 *       key opens nothing anywhere else.</li>
 * </ul>
 *
 * <p>Stateless and no CSRF: every request carries its token, there is no HTTP session to ride
 * on. The refresh cookie is {@code SameSite=Strict}, which protects refresh and logout.
 *
 * <p>401 and 403 use the standard error body ({@link SecurityErrorResponses}).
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
                        .requestMatchers("/actuator/health", "/swagger-ui/**", "/v3/api-docs/**", "/.well-known/jwks.json")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/signup", "/auth/login", "/auth/refresh", "/auth/logout",
                                "/auth/forgot-password", "/auth/reset-password")
                        .permitAll()
                        // The access table, most specific first (the first match wins).
                        // Checked here, before the body is read, so a wrong role is always 403,
                        // even with a broken body (with @PreAuthorize a broken body gives 400 first).
                        .requestMatchers("/api/users/me")
                        .hasAnyRole("CUSTOMER", "EMPLOYEE", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/users/*/role", "/api/users/*/lock", "/api/users/*/unlock")
                        .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/staff")
                        .hasRole("ADMIN")
                        .requestMatchers("/api/users/**")
                        .hasAnyRole("EMPLOYEE", "ADMIN")
                        .requestMatchers("/api/**")
                        .hasAnyRole("CUSTOMER", "EMPLOYEE", "ADMIN")
                        // Any valid token, no role needed: this is the one thing a pwdChange token can do.
                        .requestMatchers(HttpMethod.POST, "/auth/change-password")
                        .authenticated()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new JwtCurrentUserConverter()))
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler(forbidden))
                .build();
    }
}

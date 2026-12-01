package com.bank.management.ledger.config;

import com.bank.management.ledger.security.DebugAuthenticationFilter;
import com.bank.management.ledger.security.LedgerAuthenticationEntryPoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@Profile({"dev", "test"})
@EnableMethodSecurity
public class TemporarySecurityConfiguration {
    @Bean
    DebugAuthenticationFilter debugAuthenticationFilter() {
        return new DebugAuthenticationFilter();
    }

    @Bean
    SecurityFilterChain devSecurityFilterChain(
            HttpSecurity http,
            DebugAuthenticationFilter debugAuthenticationFilter,
            ObjectMapper objectMapper) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterBefore(debugAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(
                                "/actuator/health",
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/test/error")
                        .permitAll()
                        // Only the product list is public. Without the GET, POST /api/products
                        // was "permitted" here too, so an anonymous caller reached @PreAuthorize
                        // and got 403 instead of 401 (found by EndpointRoleMatrixTest).
                        .requestMatchers(HttpMethod.GET, "/api/products")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint(new LedgerAuthenticationEntryPoint(objectMapper)))
                .build();
    }
}

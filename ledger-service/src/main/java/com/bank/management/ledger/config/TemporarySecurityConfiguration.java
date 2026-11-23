package com.bank.management.ledger.config;

import com.bank.management.ledger.security.DebugAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.http.HttpStatus;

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
            DebugAuthenticationFilter debugAuthenticationFilter) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterBefore(debugAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(
                                "/actuator/health",
                                "/swagger-ui/**",
                                "/v3/api-docs/**",
                                "/api/products",
                                "/test/error")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint(
                                (request, response, authenticationException) ->
                                        response.sendError(HttpStatus.UNAUTHORIZED.value())))
                .build();
    }
}

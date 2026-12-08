package com.bank.management.common.web.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Checks {@code X-Service-Name} + {@code X-Service-Key} on internal endpoints (DESIGN §6.2).
 *
 * <p>The request passes only if the caller is in our list, the key is that caller's key, and the
 * caller may use this endpoint. Anything else gets the same 401, so the answer doesn't tell an
 * attacker which of the three was wrong. An endpoint nobody lists is closed.
 *
 * <p>Not a {@code @Component} on purpose: Spring Boot would then run it on <b>every</b> request.
 * Each service adds it to its own {@code /internal/**} security chain.
 */
public final class ServiceKeyFilter extends OncePerRequestFilter {
    public static final String SERVICE_NAME_HEADER = "X-Service-Name";
    public static final String SERVICE_KEY_HEADER = "X-Service-Key";

    private static final Logger log = LoggerFactory.getLogger(ServiceKeyFilter.class);

    private final Map<String, AllowedCaller> callers;
    private final AuthenticationEntryPoint unauthorized;

    public ServiceKeyFilter(ServiceKeyProperties properties, AuthenticationEntryPoint unauthorized) {
        this.callers = properties.callers().entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey,
                entry -> new AllowedCaller(
                        sha256(entry.getValue().key()),
                        entry.getValue().endpoints().stream().map(ServiceKeyFilter::parseEndpoint).toList())));
        this.unauthorized = unauthorized;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String name = request.getHeader(SERVICE_NAME_HEADER);
        String key = request.getHeader(SERVICE_KEY_HEADER);
        AllowedCaller caller = name == null ? null : callers.get(name);

        if (caller == null || key == null || !caller.hasKey(key) || !caller.mayCall(request)) {
            // Only a name from our own config is logged: the header is free text from outside.
            log.warn("Refused an internal call (caller: {})", caller == null ? "unknown" : name);
            SecurityContextHolder.clearContext();
            unauthorized.commence(request, response, new BadCredentialsException("Invalid service credentials"));
            return;
        }

        // The principal is the service's name, not a CurrentUser: no user is logged in here.
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(name, null, List.of()));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }

    /** {@code "GET /internal/users/{id}/summary"}. A typo stops the service at startup. */
    private static RequestMatcher parseEndpoint(String endpoint) {
        String[] parts = endpoint.trim().split("\\s+");
        if (parts.length != 2 || !List.of(HttpMethod.values()).contains(HttpMethod.valueOf(parts[0]))
                || !parts[1].startsWith("/internal/")) {
            throw new IllegalStateException(
                    "A service-key endpoint must look like 'GET /internal/...', but was '" + endpoint + "'");
        }
        return PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.valueOf(parts[0]), parts[1]);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every JVM has SHA-256", e);
        }
    }

    private record AllowedCaller(byte[] keyHash, List<RequestMatcher> endpoints) {
        /**
         * {@code String.equals} stops at the first different character, so its duration leaks how
         * much of a guess was right. {@code MessageDigest.isEqual} always takes the same time;
         * hashing first makes both sides the same length.
         */
        boolean hasKey(String key) {
            return MessageDigest.isEqual(keyHash, sha256(key));
        }

        boolean mayCall(HttpServletRequest request) {
            return endpoints.stream().anyMatch(endpoint -> endpoint.matches(request));
        }
    }
}

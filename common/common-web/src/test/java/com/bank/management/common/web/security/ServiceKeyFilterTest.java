package com.bank.management.common.web.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/** Task 3.9: two callers with different keys and endpoints, to prove each opens only its own door. */
class ServiceKeyFilterTest {
    private static final String LEDGER_KEY = "l".repeat(32);
    private static final String FRAUD_KEY = "f".repeat(32);
    private static final String SUMMARY = "/internal/users/5/summary";

    private final ServiceKeyFilter filter = filter(Map.of(
            "ledger-service", caller(LEDGER_KEY, "GET /internal/users/{id}/summary"),
            "fraud-service", caller(FRAUD_KEY, "POST /internal/other")));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rightNameKeyAndEndpointPasses() throws Exception {
        assertThat(passes("GET", SUMMARY, "ledger-service", LEDGER_KEY)).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getName()).isEqualTo("ledger-service");
    }

    @Test
    void missingOrWrongCredentialsAreRefused() throws Exception {
        assertThat(passes("GET", SUMMARY, null, null)).isFalse();
        assertThat(passes("GET", SUMMARY, "ledger-service", null)).isFalse();
        assertThat(passes("GET", SUMMARY, null, LEDGER_KEY)).isFalse();
        assertThat(passes("GET", SUMMARY, "ledger-service", "wrong")).isFalse();
        assertThat(passes("GET", SUMMARY, "unknown-service", LEDGER_KEY)).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void anotherCallersKeyIsRefused() throws Exception {
        assertThat(passes("GET", SUMMARY, "ledger-service", FRAUD_KEY)).isFalse();
    }

    /** The key is right, but this caller isn't allowed on this endpoint. */
    @Test
    void validCallerOnAnEndpointNotOnItsListIsRefused() throws Exception {
        assertThat(passes("GET", SUMMARY, "fraud-service", FRAUD_KEY)).isFalse();
        assertThat(passes("POST", SUMMARY, "ledger-service", LEDGER_KEY)).isFalse();
        assertThat(passes("GET", "/internal/users/5", "ledger-service", LEDGER_KEY)).isFalse();
        assertThat(passes("GET", "/internal/users/5/6/summary", "ledger-service", LEDGER_KEY)).isFalse();
    }

    @Test
    void missingOrShortKeyStopsTheStartupWithoutShowingTheKey() {
        for (String key : new String[] {null, "", " ".repeat(40), "too-short"}) {
            Map<String, ServiceKeyProperties.Caller> callers = Map.of("ledger-service", caller(key));
            assertThatThrownBy(() -> new ServiceKeyProperties(callers))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ledger-service")
                    .hasMessageNotContaining("too-short");
        }
    }

    @Test
    void badEndpointInTheConfigStopsTheStartup() {
        for (String endpoint : List.of("/internal/a", "GTE /internal/a", "GET /api/users")) {
            Map<String, ServiceKeyProperties.Caller> callers =
                    Map.of("ledger-service", caller(LEDGER_KEY, endpoint));
            assertThatThrownBy(() -> filter(callers)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void keyIsNotPrinted() {
        assertThat(new ServiceKeyProperties(Map.of("ledger-service", caller(LEDGER_KEY))).toString())
                .contains("ledger-service")
                .doesNotContain(LEDGER_KEY);
    }

    private boolean passes(String method, String path, String name, String key) throws Exception {
        SecurityContextHolder.clearContext();
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (name != null) {
            request.addHeader(ServiceKeyFilter.SERVICE_NAME_HEADER, name);
        }
        if (key != null) {
            request.addHeader(ServiceKeyFilter.SERVICE_KEY_HEADER, key);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        boolean passed = chain.getRequest() != null;
        assertThat(response.getStatus()).isEqualTo(passed ? 200 : 401);
        return passed;
    }

    private static ServiceKeyFilter filter(Map<String, ServiceKeyProperties.Caller> callers) {
        return new ServiceKeyFilter(new ServiceKeyProperties(callers),
                (request, response, exception) -> response.setStatus(401));
    }

    private static ServiceKeyProperties.Caller caller(String key, String... endpoints) {
        return new ServiceKeyProperties.Caller(key, List.of(endpoints));
    }
}

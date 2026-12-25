package com.bank.management.ledger.security;

import static com.bank.management.ledger.test.ErrorBodyAssert.assertErrorBody;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static com.bank.management.ledger.test.MockMvcAuthSupport.withToken;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.ledger.test.TestTokens;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every ledger endpoint × every kind of caller, in one table (DESIGN §6.3 and the API tables in §8).
 *
 * <ul>
 *   <li>nobody logged in → 401 UNAUTHORIZED</li>
 *   <li>logged in with a role the endpoint doesn't allow → 403 FORBIDDEN</li>
 *   <li>any role, but still with a temporary password ({@code pwdChange} token, §6.1) → 403 FORBIDDEN</li>
 *   <li>an allowed role → gets past security (any answer except 401, 403 or a 5xx)</li>
 * </ul>
 *
 * <p>Why one table instead of a few role tests per controller: a missing {@code @PreAuthorize}
 * is a silent bug, the endpoint just works for everybody. Here every endpoint must be listed,
 * and {@link #theTableListsEveryApiEndpoint()} fails when a new endpoint is added without a row.
 *
 * <p>The ids in the paths (999999) don't exist. That is on purpose: for allowed roles we only
 * want to see that security let them through, without moving money. "404 for someone else's
 * resource" needs real data and lives in {@code OtherUsersResourcesTest}.
 *
 * <p>The bodies are valid on purpose too: Spring validates {@code @Valid @RequestBody} while it
 * prepares the method arguments, <b>before</b> {@code @PreAuthorize} runs. With an invalid body a
 * wrong role would get 400 instead of 403 (see {@link #validationRunsBeforeTheRoleCheck()}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EndpointRoleMatrixTest {
    private static final long MISSING = 999_999L;

    enum Caller { ANONYMOUS, CUSTOMER, EMPLOYEE, ADMIN, TEMPORARY_PASSWORD }

    private static final Set<Caller> CUSTOMER = EnumSet.of(Caller.CUSTOMER);
    private static final Set<Caller> EMPLOYEE = EnumSet.of(Caller.EMPLOYEE);
    private static final Set<Caller> ADMIN = EnumSet.of(Caller.ADMIN);
    private static final Set<Caller> STAFF = EnumSet.of(Caller.EMPLOYEE, Caller.ADMIN);
    private static final Set<Caller> ANY_ROLE = EnumSet.of(Caller.CUSTOMER, Caller.EMPLOYEE, Caller.ADMIN);
    private static final Set<Caller> EVERYONE = EnumSet.allOf(Caller.class);

    /**
     * @param pattern the mapping as Spring knows it, used to check the table is complete
     * @param uri a concrete request for that mapping (may carry a query string)
     */
    record Endpoint(String method, String pattern, String uri, Set<Caller> allowed, String body) {
        @Override
        public String toString() {
            return method + " " + uri;
        }

        String path() {
            int query = uri.indexOf('?');
            return query < 0 ? uri : uri.substring(0, query);
        }
    }

    private static final String PRODUCT = """
            {"code":"MATRIX_TEST","name":"Matrix test","monthlyFee":0,"annualInterestRate":0,
             "defaultOverdraftLimit":0,"defaultDailyTransferLimit":100,"defaultPerTransferLimit":50,
             "maxAccountsPerUser":1,"active":true}""";
    private static final String LIMITS =
            """
            {"dailyTransferLimit":100,"perTransferLimit":50,"overdraftLimit":0}""";
    private static final String CASH = """
            {"accountId":%d,"amount":10.00}""".formatted(MISSING);
    private static final String TRANSFER = """
            {"fromAccountId":%d,"toAccountNumber":"127001000000000000000109","amount":10.00}"""
            .formatted(MISSING);

    static List<Endpoint> endpoints() {
        return List.of(
                // Products
                e("GET", "/api/products", "/api/products", EVERYONE, null),
                e("GET", "/api/products", "/api/products?includeInactive=true", ADMIN, null),
                e("POST", "/api/products", "/api/products", ADMIN, PRODUCT),
                e("PUT", "/api/products/{id}", "/api/products/" + MISSING, ADMIN, PRODUCT),
                e("PUT", "/api/products/{id}/deactivate", "/api/products/" + MISSING + "/deactivate", ADMIN, null),
                e("PUT", "/api/products/{id}/activate", "/api/products/" + MISSING + "/activate", ADMIN, null),
                // Accounts
                e("POST", "/api/accounts", "/api/accounts", CUSTOMER, "{\"productCode\":\"CURRENT\"}"),
                e("POST", "/api/accounts/for-user/{userId}", "/api/accounts/for-user/555", EMPLOYEE,
                        "{\"productCode\":\"CURRENT\"}"),
                e("GET", "/api/accounts/my", "/api/accounts/my", CUSTOMER, null),
                e("GET", "/api/accounts/lookup", "/api/accounts/lookup?number=127001000000000000000109",
                        ANY_ROLE, null),
                e("GET", "/api/accounts/{id}", "/api/accounts/" + MISSING, ANY_ROLE, null),
                e("PUT", "/api/accounts/{id}/limits", "/api/accounts/" + MISSING + "/limits", ADMIN, LIMITS),
                e("POST", "/api/accounts/{id}/close", "/api/accounts/" + MISSING + "/close",
                        EnumSet.of(Caller.CUSTOMER, Caller.EMPLOYEE), null),
                e("POST", "/api/accounts/search", "/api/accounts/search", STAFF, "{}"),
                // Freezes
                e("POST", "/api/accounts/{accountId}/freezes", "/api/accounts/" + MISSING + "/freezes",
                        EMPLOYEE, "{\"reason\":\"Matrix test\"}"),
                e("POST", "/api/accounts/{accountId}/freezes/{freezeId}/release",
                        "/api/accounts/" + MISSING + "/freezes/" + MISSING + "/release", STAFF, "{}"),
                // Statements
                e("GET", "/api/accounts/{accountId}/statement", "/api/accounts/" + MISSING + "/statement",
                        ANY_ROLE, null),
                e("GET", "/api/accounts/{accountId}/statement/export",
                        "/api/accounts/" + MISSING + "/statement/export?from=2026-01-01&to=2026-01-31",
                        ANY_ROLE, null),
                e("GET", "/api/accounts/{accountId}/balance-history",
                        "/api/accounts/" + MISSING + "/balance-history", ANY_ROLE, null),
                e("GET", "/api/accounts/{accountId}/monthly-summary",
                        "/api/accounts/" + MISSING + "/monthly-summary", ANY_ROLE, null),
                // Cash desk
                e("POST", "/api/cash/deposits", "/api/cash/deposits", EMPLOYEE, CASH),
                e("POST", "/api/cash/withdrawals", "/api/cash/withdrawals", EMPLOYEE, CASH),
                e("GET", "/api/cash/operations", "/api/cash/operations", STAFF, null),
                e("POST", "/api/cash/operations/{id}/approve", "/api/cash/operations/" + MISSING + "/approve",
                        STAFF, null),
                e("POST", "/api/cash/operations/{id}/reject", "/api/cash/operations/" + MISSING + "/reject",
                        STAFF, null),
                // Transfers
                e("POST", "/api/transfers", "/api/transfers", CUSTOMER, TRANSFER),
                e("GET", "/api/transfers/my", "/api/transfers/my", CUSTOMER, null),
                e("GET", "/api/transfers/{id}", "/api/transfers/" + MISSING, ANY_ROLE, null),
                e("GET", "/api/transfers/by-reference/{reference}", "/api/transfers/by-reference/" + MISSING, ANY_ROLE, null),
                e("POST", "/api/transfers/{id}/cancel", "/api/transfers/" + MISSING + "/cancel", CUSTOMER, null),
                e("POST", "/api/transfers/search", "/api/transfers/search", STAFF, "{}"),
                // Journal
                e("GET", "/api/journal-entries/{id}", "/api/journal-entries/" + MISSING, STAFF, null),
                e("POST", "/api/journal-entries/{id}/reverse", "/api/journal-entries/" + MISSING + "/reverse",
                        ADMIN, "{\"reason\":\"Matrix test reversal\"}"),
                // Admin
                e("GET", "/api/admin/stats", "/api/admin/stats", ADMIN, null),
                // ReconciliationController
                e("POST", "/api/admin/reconciliation/run", "/api/admin/reconciliation/run", ADMIN, null),
                e("GET", "/api/admin/reconciliation/runs", "/api/admin/reconciliation/runs", ADMIN, null),
                e("GET", "/api/admin/reconciliation/runs/{id}", "/api/admin/reconciliation/runs/" + MISSING, ADMIN, null));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    static Stream<Endpoint> protectedEndpoints() {
        return endpoints().stream().filter(endpoint -> !endpoint.allowed().contains(Caller.ANONYMOUS));
    }

    static Stream<Arguments> deniedCalls() {
        return endpoints().stream().flatMap(endpoint -> EnumSet.complementOf(EnumSet.copyOf(endpoint.allowed()))
                .stream()
                .filter(caller -> caller != Caller.ANONYMOUS)
                .map(caller -> Arguments.of(endpoint, caller)));
    }

    static Stream<Arguments> allowedCalls() {
        return endpoints().stream().flatMap(endpoint -> endpoint.allowed().stream()
                .map(caller -> Arguments.of(endpoint, caller)));
    }

    @ParameterizedTest(name = "{0} without login → 401")
    @MethodSource("protectedEndpoints")
    void anonymousCallerGets401(Endpoint endpoint) throws Exception {
        assertErrorBody(call(endpoint, Caller.ANONYMOUS), 401, "UNAUTHORIZED", endpoint.path());
    }

    @ParameterizedTest(name = "{0} as {1} → 403")
    @MethodSource("deniedCalls")
    void wrongRoleGets403(Endpoint endpoint, Caller caller) throws Exception {
        assertErrorBody(call(endpoint, caller), 403, "FORBIDDEN", endpoint.path());
    }

    @ParameterizedTest(name = "{0} as {1} → allowed")
    @MethodSource("allowedCalls")
    void allowedRoleGetsPastSecurity(Endpoint endpoint, Caller caller) throws Exception {
        MvcResult result = call(endpoint, caller);
        int status = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString();
        assertTrue(status != 401 && status != 403 && status < 500,
                () -> endpoint + " as " + caller + " got " + status + ": " + body);
    }

    /** Fails when an endpoint is added (or removed) without updating the table above. */
    @Test
    void theTableListsEveryApiEndpoint() {
        Set<String> mapped = new TreeSet<>();
        handlerMapping.getHandlerMethods().keySet().forEach(info -> info.getPatternValues().stream()
                .filter(pattern -> pattern.startsWith("/api/"))
                .forEach(pattern -> info.getMethodsCondition().getMethods()
                        .forEach(method -> mapped.add(method.name() + " " + pattern))));
        Set<String> listed = new TreeSet<>();
        endpoints().forEach(endpoint -> listed.add(endpoint.method() + " " + endpoint.pattern()));

        assertEquals(mapped, listed);
    }

    /**
     * Documents a Spring behaviour, it is not a rule we chose: the body is checked before the
     * role, so a customer sending a broken body to an admin endpoint learns "400", not "403".
     * Nothing leaks that the public API docs don't already show, and no code runs.
     */
    @Test
    void validationRunsBeforeTheRoleCheck() throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.put("/api/accounts/" + MISSING + "/limits")
                        .with(asCustomer(101))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn();

        assertErrorBody(result, 400, "VALIDATION_FAILED", "/api/accounts/" + MISSING + "/limits");
    }

    private MvcResult call(Endpoint endpoint, Caller caller) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders
                .request(HttpMethod.valueOf(endpoint.method()), endpoint.uri())
                // Money-moving POSTs need a key; a fresh one each time so no call is a replay.
                .header("Idempotency-Key", "matrix-" + UUID.randomUUID());
        if (endpoint.body() != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(endpoint.body());
        }
        switch (caller) {
            case CUSTOMER -> request.with(asCustomer(101));
            case EMPLOYEE -> request.with(asEmployee(201));
            case ADMIN -> request.with(asAdmin(301));
            // All three roles in the token, and still none of them counts.
            case TEMPORARY_PASSWORD -> request.with(
                    withToken(TestTokens.mustChangePassword(401, "CUSTOMER", "EMPLOYEE", "ADMIN")));
            case ANONYMOUS -> {
                // no token
            }
        }
        return mockMvc.perform(request).andReturn();
    }

    private static Endpoint e(String method, String pattern, String uri, Set<Caller> allowed, String body) {
        return new Endpoint(method, pattern, uri, allowed, body);
    }
}

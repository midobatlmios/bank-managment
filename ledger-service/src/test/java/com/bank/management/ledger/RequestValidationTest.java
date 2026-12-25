package com.bank.management.ledger;

import static com.bank.management.ledger.test.ErrorBodyAssert.assertErrorBody;
import static com.bank.management.ledger.test.ErrorBodyAssert.errorFields;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;

/**
 * One bad request per input of every controller, sent by a role that is allowed to call it.
 * Each must answer {@code 400 VALIDATION_FAILED} with the standard body (DESIGN §12) and name
 * the field that is wrong in {@code errors[]}, so a client (or the frontend) can show the
 * message next to the right input.
 *
 * <p>Three kinds of input are covered, because Spring rejects each in a different place:
 * a JSON body ({@code @Valid @RequestBody}), a query parameter with a constraint
 * ({@code @Min}, {@code @Max}: Spring's method validation), and a value of the wrong type
 * (a date or enum that doesn't parse). The global handler must turn all three into the same body.
 *
 * <p>Paths use ids that don't exist: validation answers before any lookup.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RequestValidationTest {
    private static final long MISSING = 999_999L;

    record BadRequest(String controller, String method, String uri, RequestPostProcessor caller, String body,
            String field) {
        @Override
        public String toString() {
            return controller + ": " + method + " " + uri + " → " + field;
        }

        String path() {
            int query = uri.indexOf('?');
            return query < 0 ? uri : uri.substring(0, query);
        }
    }

    static Stream<BadRequest> badRequests() {
        RequestPostProcessor customer = asCustomer(101);
        RequestPostProcessor employee = asEmployee(201);
        RequestPostProcessor admin = asAdmin(301);
        String accounts = "/api/accounts/" + MISSING;
        return Stream.of(
                // ProductController
                bad("Product", "POST", "/api/products", admin, "{\"code\":\"lower case\"}", "code"),
                bad("Product", "PUT", "/api/products/" + MISSING, admin,
                        "{\"code\":\"OK\",\"name\":\"x\",\"monthlyFee\":0,\"annualInterestRate\":100.01,"
                                + "\"defaultOverdraftLimit\":0,\"defaultDailyTransferLimit\":0,"
                                + "\"defaultPerTransferLimit\":0,\"maxAccountsPerUser\":1,\"active\":true}",
                        "annualInterestRate"),
                bad("Product", "PUT", "/api/products/abc/deactivate", admin, null, "id"),
                bad("Product", "PUT", "/api/products/abc/activate", admin, null, "id"),
                bad("Product", "GET", "/api/products?includeInactive=maybe", admin, null, "includeInactive"),
                // AccountController
                bad("Account", "POST", "/api/accounts", customer, "{\"productCode\":\"\"}", "productCode"),
                bad("Account", "POST", "/api/accounts/for-user/555", employee, "{}", "productCode"),
                bad("Account", "GET", "/api/accounts/abc", customer, null, "id"),
                bad("Account", "PUT", accounts + "/limits", admin,
                        "{\"dailyTransferLimit\":-1,\"perTransferLimit\":0,\"overdraftLimit\":0}",
                        "dailyTransferLimit"),
                // A rule across two fields (@AssertTrue) is reported under its property name.
                bad("Account", "PUT", accounts + "/limits", admin,
                        "{\"dailyTransferLimit\":10,\"perTransferLimit\":20,\"overdraftLimit\":0}",
                        "perTransferWithinDaily"),
                bad("Account", "POST", "/api/accounts/search", employee, "{\"accountNumber\":\"123\"}",
                        "accountNumber"),
                bad("Account", "POST", "/api/accounts/search", admin, "{\"size\":101}", "size"),
                // AccountFreezeController
                bad("Freeze", "POST", accounts + "/freezes", employee, "{\"reason\":\" \"}", "reason"),
                bad("Freeze", "POST", accounts + "/freezes/" + MISSING + "/release", employee,
                        "{\"note\":\"" + "x".repeat(501) + "\"}", "note"),
                // StatementController
                bad("Statement", "GET", accounts + "/statement?size=0", customer, null, "size"),
                bad("Statement", "GET", accounts + "/statement/export?from=2026-13-01&to=2026-01-31", customer,
                        null, "from"),
                // CashController
                bad("Cash", "POST", "/api/cash/deposits", employee, "{\"accountId\":1,\"amount\":0}", "amount"),
                bad("Cash", "POST", "/api/cash/withdrawals", employee, "{\"amount\":10.00}", "accountId"),
                bad("Cash", "GET", "/api/cash/operations?status=WAITING", employee, null, "status"),
                bad("Cash", "POST", "/api/cash/operations/abc/approve", employee, null, "id"),
                // TransferController
                bad("Transfer", "POST", "/api/transfers", customer,
                        "{\"fromAccountId\":1,\"toAccountNumber\":\"127001000000000000000109\",\"amount\":1.001}",
                        "amount"),
                bad("Transfer", "GET", "/api/transfers/my?size=101", customer, null, "size"),
                bad("Transfer", "POST", "/api/transfers/search", employee, "{\"from\":\"yesterday\"}", "from"),
                bad("Transfer", "POST", "/api/transfers/abc/cancel", customer, null, "id"),
                // JournalEntryController
                bad("Journal", "POST", "/api/journal-entries/" + MISSING + "/reverse", admin, "{\"reason\":\"oops\"}",
                        "reason"),
                bad("Journal", "GET", "/api/journal-entries/abc", employee, null, "id"),
                // AdminStatsController
                bad("AdminStats", "GET", "/api/admin/stats?days=367", admin, null, "days"),
                // ReconciliationController
                bad("Reconciliation", "GET", "/api/admin/reconciliation/runs?page=-1", admin, null, "page"),
                bad("Reconciliation", "GET", "/api/admin/reconciliation/runs?size=101", admin, null, "size"));
    }

    @Autowired
    private MockMvc mockMvc;

    @ParameterizedTest(name = "{0}")
    @MethodSource("badRequests")
    void badInputGets400WithTheStandardBodyNamingTheField(BadRequest bad) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders
                .request(HttpMethod.valueOf(bad.method()), bad.uri())
                .header("Idempotency-Key", "validation-" + UUID.randomUUID())
                .with(bad.caller());
        if (bad.body() != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(bad.body());
        }
        MvcResult result = mockMvc.perform(request).andReturn();

        JsonNode body = assertErrorBody(result, 400, "VALIDATION_FAILED", bad.path());
        List<String> fields = errorFields(body);
        assertTrue(fields.contains(bad.field()), () -> "errors[] should name '" + bad.field() + "' but was " + fields);
        body.get("errors").forEach(error -> assertTrue(
                !error.get("message").asString().isBlank(), "every field error needs a message"));
    }

    private static BadRequest bad(String controller, String method, String uri, RequestPostProcessor caller,
            String body, String field) {
        return new BadRequest(controller, method, uri, caller, body, field);
    }
}

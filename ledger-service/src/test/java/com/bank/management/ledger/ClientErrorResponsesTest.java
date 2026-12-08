package com.bank.management.ledger;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Client mistakes that Spring catches before our code runs must get a 4xx with the standard
 * body (DESIGN §12), not a 500. This runs the whole app on purpose: the bug was about which
 * handler Spring picks when GlobalExceptionHandler's catch-all is loaded, which only a full
 * context shows. No database rows are written: every request fails before reaching a service.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ClientErrorResponsesTest {
    private static final long USER = 1;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void malformedJsonIs400() throws Exception {
        assertStandardBody(postTransfer(MediaType.APPLICATION_JSON, "{not json"), 400, "VALIDATION_FAILED");
    }

    @Test
    void missingBodyIs400() throws Exception {
        assertStandardBody(postTransfer(MediaType.APPLICATION_JSON, ""), 400, "VALIDATION_FAILED");
    }

    @Test
    void wrongTypeInsideTheBodyIs400AndDoesNotEchoTheValue() throws Exception {
        String secretLookingValue = "127001000000000000000155";
        assertStandardBody(
                        postTransfer(MediaType.APPLICATION_JSON, "{\"amount\": {\"x\": \"" + secretLookingValue + "\"}}"),
                        400,
                        "VALIDATION_FAILED")
                .andExpect(content().string(not(containsString(secretLookingValue))));
    }

    /** Not "abc": the random correlation id in the body is hexadecimal and sometimes contains it. */
    @Test
    void queryParameterOfTheWrongTypeIs400NamingTheField() throws Exception {
        assertStandardBody(
                        mockMvc.perform(get("/api/transfers/my").param("size", "wrong").with(asCustomer(USER))),
                        400,
                        "VALIDATION_FAILED")
                .andExpect(jsonPath("$.errors[0].field").value("size"))
                .andExpect(content().string(not(containsString("wrong"))));
    }

    @Test
    void unknownEnumValueIs400() throws Exception {
        assertStandardBody(
                        mockMvc.perform(get("/api/transfers/my").param("status", "NOPE").with(asCustomer(USER))),
                        400,
                        "VALIDATION_FAILED")
                .andExpect(jsonPath("$.errors[0].field").value("status"));
    }

    @Test
    void pathVariableOfTheWrongTypeIs400() throws Exception {
        assertStandardBody(
                        mockMvc.perform(get("/api/transfers/abc").with(asCustomer(USER))),
                        400,
                        "VALIDATION_FAILED")
                .andExpect(jsonPath("$.errors[0].field").value("id"));
    }

    @Test
    void unknownPathIs404() throws Exception {
        assertStandardBody(
                mockMvc.perform(get("/api/nothing-here").with(asCustomer(USER))), 404, "NOT_FOUND");
    }

    @Test
    void wrongMethodIs405WithAnAllowHeader() throws Exception {
        assertStandardBody(
                        mockMvc.perform(delete("/api/transfers/my").with(asCustomer(USER))),
                        405,
                        "METHOD_NOT_ALLOWED")
                .andExpect(header().string("Allow", containsString("GET")));
    }

    @Test
    void wrongContentTypeIs415() throws Exception {
        assertStandardBody(postTransfer(MediaType.TEXT_PLAIN, "x"), 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    private ResultActions postTransfer(MediaType contentType, String body) throws Exception {
        return mockMvc.perform(post("/api/transfers")
                .with(asCustomer(USER))
                .header("Idempotency-Key", "client-error-test")
                .contentType(contentType)
                .content(body));
    }

    private static ResultActions assertStandardBody(ResultActions actions, int status, String code)
            throws Exception {
        return actions
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.path").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(jsonPath("$.errors").isArray())
                .andExpect(header().exists("X-Correlation-Id"));
    }
}

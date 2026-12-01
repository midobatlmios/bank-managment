package com.bank.management.ledger.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.web.filter.CorrelationIdFilter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks the one error body every endpoint must use (DESIGN §12):
 * {@code { code, message, timestamp, path, correlationId, errors }}, nothing more, nothing less.
 */
public final class ErrorBodyAssert {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> FIELDS =
            new TreeSet<>(List.of("code", "message", "timestamp", "path", "correlationId", "errors"));

    private ErrorBodyAssert() {
    }

    /** Asserts status, code and the full shape. Returns the parsed body for extra checks. */
    public static JsonNode assertErrorBody(MvcResult result, int status, String code, String path) throws Exception {
        MockHttpServletResponse response = result.getResponse();
        String text = response.getContentAsString();
        assertEquals(status, response.getStatus(), () -> "status, body was: " + text);
        JsonNode body = JSON.readTree(text);

        Set<String> fields = new TreeSet<>();
        body.propertyNames().forEach(fields::add);
        assertEquals(FIELDS, fields, "error body fields");
        assertEquals(code, body.get("code").asString());
        assertFalse(body.get("message").asString().isBlank(), "message must not be blank");
        Instant.parse(body.get("timestamp").asString());
        assertEquals(path, body.get("path").asString());
        String correlationId = body.get("correlationId").asString();
        assertFalse(correlationId.isBlank(), "correlationId must not be blank");
        assertEquals(correlationId, response.getHeader(CorrelationIdFilter.HEADER_NAME),
                "the body and the X-Correlation-Id header must carry the same id");
        assertTrue(body.get("errors").isArray(), "errors must be an array (empty when there are none)");
        return body;
    }

    /** The field names listed in {@code errors[]}. */
    public static List<String> errorFields(JsonNode body) {
        List<String> fields = new ArrayList<>();
        body.get("errors").forEach(error -> fields.add(error.get("field").asString()));
        return fields;
    }
}

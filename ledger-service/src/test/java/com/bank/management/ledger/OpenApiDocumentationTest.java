package com.bank.management.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 1.28: "Swagger: every endpoint has a summary and example".
 *
 * <p>Reads the generated OpenAPI document, the same one Swagger UI shows, and checks it,
 * instead of trusting that each controller method was annotated. When a later task adds an
 * endpoint without docs, this test says exactly which one.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiDocumentationTest {
    private static final List<String> METHODS = List.of("get", "post", "put", "delete", "patch");

    @Autowired
    private MockMvc mockMvc;

    private JsonNode api;

    @BeforeEach
    void loadApiDocs() throws Exception {
        api = new ObjectMapper().readTree(mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void everyEndpointHasASummary() {
        List<String> missing = new ArrayList<>();
        forEachOperation((name, operation) -> {
            if (!operation.hasNonNull("summary") || operation.get("summary").asText().isBlank()) {
                missing.add(name);
            }
        });
        assertEquals(List.of(), missing, "endpoints without @Operation(summary = ...)");
    }

    @Test
    void everyRequestBodyFieldHasAnExample() {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, JsonNode> schema : api.path("components").path("schemas").properties()) {
            if (!schema.getKey().endsWith("Request")) {
                continue;
            }
            for (Map.Entry<String, JsonNode> field : schema.getValue().path("properties").properties()) {
                if (!field.getValue().has("example") && !field.getValue().has("examples")) {
                    missing.add(schema.getKey() + "." + field.getKey());
                }
            }
        }
        assertEquals(List.of(), missing, "request fields without @Schema(example = ...)");
    }

    @Test
    void everyEndpointIsDocumented() {
        List<String> operations = new ArrayList<>();
        forEachOperation((name, operation) -> operations.add(name));
        // 29 endpoints in Phase 1. If this number changes, a test above already checked the new ones.
        assertTrue(operations.size() >= 29, "found only " + operations.size() + ": " + operations);
    }

    @Test
    void theBearerTokenIsDescribedSoTryItOutWorks() {
        JsonNode schemes = api.path("components").path("securitySchemes");
        assertEquals("bearer", schemes.path("bearerAuth").path("scheme").asText(), schemes.toString());
    }

    private void forEachOperation(java.util.function.BiConsumer<String, JsonNode> action) {
        for (Map.Entry<String, JsonNode> path : api.path("paths").properties()) {
            for (String method : METHODS) {
                JsonNode operation = path.getValue().get(method);
                if (operation != null) {
                    action.accept(method.toUpperCase() + " " + path.getKey(), operation);
                }
            }
        }
    }
}

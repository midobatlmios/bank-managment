package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ProductControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountProductRepository repository;

    @Test
    void activeProductsArePublic() throws Exception {
        mockMvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'CURRENT')].code").exists())
                .andExpect(jsonPath("$[?(@.code == 'SAVINGS')].code").exists());
    }

    @Test
    void adminCanCreateProduct() throws Exception {
        mockMvc.perform(post("/api/products")
                        .with(asAdmin(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validProductJson("BUSINESS", "Business Account")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("BUSINESS"))
                .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    void invalidCodeReturnsValidationError() throws Exception {
        mockMvc.perform(post("/api/products")
                        .with(asAdmin(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validProductJson("bad-code", "Bad Code")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void perTransferLimitCannotExceedDailyLimit() throws Exception {
        mockMvc.perform(post("/api/products")
                        .with(asAdmin(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "code":"LIMIT_TEST",
                                  "name":"Limit Test",
                                  "monthlyFee":0,
                                  "annualInterestRate":0,
                                  "defaultOverdraftLimit":0,
                                  "defaultDailyTransferLimit":100,
                                  "defaultPerTransferLimit":101,
                                  "maxAccountsPerUser":1,
                                  "active":true
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void duplicateCodeReturnsConflict() throws Exception {
        mockMvc.perform(post("/api/products")
                        .with(asAdmin(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validProductJson("CURRENT", "Duplicate Current")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void customerCannotCreateProduct() throws Exception {
        mockMvc.perform(post("/api/products")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validProductJson("CUSTOMER_TEST", "Customer Test")))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanUpdateAndDeactivateProduct() throws Exception {
        AccountProduct product = repository.findByCode("CURRENT").orElseThrow();

        mockMvc.perform(put("/api/products/{id}", product.getId())
                        .with(asAdmin(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validProductJson("CURRENT", "Updated Current")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated Current"));

        mockMvc.perform(put("/api/products/{id}/deactivate", product.getId())
                        .with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void aDeactivatedProductIsListedForTheAdminOnlyAndCanBeReactivated() throws Exception {
        AccountProduct product = repository.findByCode("SAVINGS").orElseThrow();
        mockMvc.perform(put("/api/products/{id}/deactivate", product.getId()).with(asAdmin(1)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'SAVINGS')]").isEmpty());
        mockMvc.perform(get("/api/products").param("includeInactive", "true").with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'SAVINGS')].active").value(false))
                .andExpect(jsonPath("$[?(@.code == 'CURRENT')].active").value(true));

        mockMvc.perform(put("/api/products/{id}/activate", product.getId()).with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.name").value(product.getName()));
        mockMvc.perform(get("/api/products"))
                .andExpect(jsonPath("$[?(@.code == 'SAVINGS')].active").value(true));
    }

    @Test
    void withoutTheFlagAnAdminAlsoGetsActiveProductsOnly() throws Exception {
        AccountProduct product = repository.findByCode("SAVINGS").orElseThrow();
        mockMvc.perform(put("/api/products/{id}/deactivate", product.getId()).with(asAdmin(1)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/products").with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'SAVINGS')]").isEmpty());
    }

    /** Spring reads "TRUE", "1", "yes" and "on" as true: none of them opens the admin's list. */
    @Test
    void otherSpellingsOfTrueAreRefusedToo() throws Exception {
        for (String value : new String[] {"TRUE", "1", "yes", "on"}) {
            mockMvc.perform(get("/api/products").param("includeInactive", value))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/products").param("includeInactive", value).with(asCustomer(15)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void activatingAnUnknownProductIsNotFound() throws Exception {
        mockMvc.perform(put("/api/products/{id}/activate", 999_999).with(asAdmin(1)))
                .andExpect(status().isNotFound());
    }

    private String validProductJson(String code, String name) {
        return """
                {
                  "code":"%s",
                  "name":"%s",
                  "monthlyFee":10,
                  "annualInterestRate":1.5,
                  "defaultOverdraftLimit":500,
                  "defaultDailyTransferLimit":5000,
                  "defaultPerTransferLimit":2000,
                  "maxAccountsPerUser":2,
                  "active":true
                }
                """.formatted(code, name);
    }
}

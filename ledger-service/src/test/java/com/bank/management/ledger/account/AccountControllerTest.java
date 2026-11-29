package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AccountControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Test
    void openingAnAccountWritesOneAccountOpenedEventWithMaskedNumber() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode account = objectMapper.readTree(result.getResponse().getContentAsString());
        long accountId = account.get("id").asLong();
        String accountNumber = account.get("accountNumber").asText();

        // A refused second opening (409) must not write an event.
        mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isConflict());

        java.util.List<String> payloads = jdbcTemplate.queryForList(
                "SELECT payload FROM outbox_events WHERE event_type = 'account.opened' "
                        + "AND aggregate_type = 'account' AND aggregate_id = ?",
                String.class,
                Long.toString(accountId));
        org.junit.jupiter.api.Assertions.assertEquals(1, payloads.size());
        JsonNode event = objectMapper.readTree(payloads.get(0));
        JsonNode payload = event.get("payload");
        org.junit.jupiter.api.Assertions.assertEquals(accountId, payload.get("accountId").asLong());
        org.junit.jupiter.api.Assertions.assertEquals(15, payload.get("userId").asLong());
        org.junit.jupiter.api.Assertions.assertEquals("CURRENT", payload.get("productCode").asText());
        String maskedNumber = payload.get("accountNumber").asText();
        org.junit.jupiter.api.Assertions.assertEquals(
                "*".repeat(20) + accountNumber.substring(20),
                maskedNumber,
                "the full account number must never leave the ledger in an event");
        org.junit.jupiter.api.Assertions.assertEquals(
                0,
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM outbox_events WHERE payload LIKE ?",
                        Integer.class,
                        "%" + accountNumber + "%"));
    }

    @Test
    void customerCanOpenAccountWithProductDefaultsAndZeroBalance() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(15))
                .andExpect(jsonPath("$.ownerDisplayName").value("User 15."))
                .andExpect(jsonPath("$.productCode").value("CURRENT"))
                .andExpect(jsonPath("$.currency").value("MAD"))
                .andExpect(jsonPath("$.balance").value(0))
                .andExpect(jsonPath("$.overdraftLimit").value(1000))
                .andExpect(jsonPath("$.dailyTransferLimit").value(5000))
                .andExpect(jsonPath("$.perTransferLimit").value(2000))
                .andReturn();

        JsonNode account = objectMapper.readTree(result.getResponse().getContentAsString());
        String accountNumber = account.get("accountNumber").asText();
        org.junit.jupiter.api.Assertions.assertEquals(24, accountNumber.length());
        org.junit.jupiter.api.Assertions.assertEquals(
                1,
                accountRepository.countCustomerAccountsForOwnerAndProduct(
                        15,
                        productRepository.findByCode("CURRENT").orElseThrow().getId()));
    }

    @Test
    void customerCannotExceedProductAccountLimit() throws Exception {
        mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void inactiveProductCannotBeOpened() throws Exception {
        AccountProduct product = productRepository.findByCode("CURRENT").orElseThrow();
        product.update(
                product.getName(),
                product.getMonthlyFee(),
                product.getAnnualInterestRate(),
                product.getDefaultOverdraftLimit(),
                product.getDefaultDailyTransferLimit(),
                product.getDefaultPerTransferLimit(),
                product.getMaxAccountsPerUser(),
                false,
                java.time.Instant.now());
        productRepository.saveAndFlush(product);

        mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isConflict());
    }

    @Test
    void customerCannotReadAnotherUsersAccount() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isCreated())
                .andReturn();
        long accountId = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asLong();

        mockMvc.perform(get("/api/accounts/{id}", accountId).with(asCustomer(16)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void customerCanListAndReadOwnAccounts() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts")
                        .with(asCustomer(15))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("SAVINGS")))
                .andExpect(status().isCreated())
                .andReturn();
        long accountId = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id")
                .asLong();

        mockMvc.perform(get("/api/accounts/my").with(asCustomer(15)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].productCode").value("SAVINGS"));
        mockMvc.perform(get("/api/accounts/{id}", accountId).with(asCustomer(15)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(accountId));
    }

    @Test
    void employeeCanOpenAccountForUser() throws Exception {
        mockMvc.perform(post("/api/accounts/for-user/{userId}", 15)
                        .with(asEmployee(7))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(openRequest("CURRENT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(15));
    }

    private String openRequest(String productCode) {
        return """
                {"productCode":"%s"}
                """.formatted(productCode);
    }
}

package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** Task 1.23. The lookup only reads, so each test can simply be rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AccountLookupTest {
    private static final long OWNER = 15;
    private static final long SOMEONE_ELSE = 99;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private LedgerAccount account;

    @BeforeEach
    void createAccount() {
        account = accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                productRepository.findByCode("CURRENT").orElseThrow(),
                OWNER,
                "Yassine A.",
                Instant.now()));
    }

    @Test
    void anyLoggedInUserCanLookUpAnActiveAccountAndSeesOnlyThreeFields() throws Exception {
        lookup(account.getAccountNumber(), SOMEONE_ELSE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountNumber").value(account.getAccountNumber()))
                .andExpect(jsonPath("$.ownerDisplayName").value("Yassine A."))
                .andExpect(jsonPath("$.currency").value("MAD"))
                // §6.4: never the balance, and no internal ids that could be used elsewhere.
                .andExpect(jsonPath("$.balance").doesNotExist())
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.ownerUserId").doesNotExist())
                .andExpect(jsonPath("$.length()").value(3));

        mockMvc.perform(get("/api/accounts/lookup")
                        .param("number", account.getAccountNumber())
                        .with(asEmployee(7)))
                .andExpect(status().isOk());
    }

    @Test
    void closedAccountIsNotFound() throws Exception {
        jdbcTemplate.update("UPDATE ledger_accounts SET status = 'CLOSED' WHERE id = ?", account.getId());
        // MockMvc runs in this test's transaction: clear Hibernate's cache so it re-reads the row.
        entityManager.clear();

        String closedMessage = lookup(account.getAccountNumber(), SOMEONE_ELSE)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();

        // A valid number nobody has gets the very same answer, so "closed" can't be told apart.
        String unusedNumber = accountNumberGenerator.generate(9_999_999_999_999_999L);
        String missingMessage = lookup(unusedNumber, SOMEONE_ELSE)
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        assertEquals(messageOf(closedMessage), messageOf(missingMessage));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "12345",                        // too short
        "1270010000000000000001551",    // 25 digits
        "12700100000000000000015A",     // not only digits
        " 127001000000000000000155",    // spaces count
    })
    void malformedNumberIsRejectedWith400(String number) throws Exception {
        lookup(number, SOMEONE_ELSE)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void numberWithAWrongCheckKeyIsRejectedWith400() throws Exception {
        // One typed digit wrong: the mod-97 check key catches it (§8.2), so it's a 400 and not a 404.
        String number = account.getAccountNumber();
        char changed = number.charAt(10) == '9' ? '8' : (char) (number.charAt(10) + 1);
        String typo = number.substring(0, 10) + changed + number.substring(11);

        lookup(typo, SOMEONE_ELSE)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void numberOfAnotherBankIsRejectedWith400() throws Exception {
        // Same branch and sequence, other bank code, with its own correct check key.
        String base = "999" + account.getAccountNumber().substring(3, 22);
        int key = 97 - new java.math.BigInteger(base).mod(java.math.BigInteger.valueOf(97)).intValue();
        String otherBank = base + String.format("%02d", key);

        lookup(otherBank, SOMEONE_ELSE)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void missingNumberIsRejectedWith400() throws Exception {
        mockMvc.perform(get("/api/accounts/lookup").with(asCustomer(SOMEONE_ELSE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void lookupRequiresALoggedInUser() throws Exception {
        mockMvc.perform(get("/api/accounts/lookup").param("number", account.getAccountNumber()))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions lookup(String number, long userId) throws Exception {
        return mockMvc.perform(get("/api/accounts/lookup")
                .param("number", number)
                .with(asCustomer(userId)));
    }

    private static String messageOf(String json) {
        return new tools.jackson.databind.ObjectMapper().readTree(json).get("message").asText();
    }
}

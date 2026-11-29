package com.bank.management.ledger.account;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.ledger.journal.JournalEntryDraft;
import com.bank.management.ledger.journal.PostingDirection;
import com.bank.management.ledger.journal.PostingLine;
import com.bank.management.ledger.journal.PostingService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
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
class AccountFreezeControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AccountProductRepository productRepository;

    @Autowired
    private AccountNumberGenerator accountNumberGenerator;

    @Autowired
    private LedgerAccountRepository accountRepository;

    @Autowired
    private AccountFreezeRepository freezeRepository;

    @Autowired
    private AccountFreezeService freezeService;

    @Autowired
    private PostingService postingService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void employeeCanAddMultipleFreezesAndReleaseOnlyOne() throws Exception {
        LedgerAccount account = createCustomerAccount(15);

        long firstFreezeId = createFreeze(account.getId(), "Manual review");
        long secondFreezeId = createFreeze(account.getId(), "Additional review");

        mockMvc.perform(post(
                                "/api/accounts/{accountId}/freezes/{freezeId}/release",
                                account.getId(),
                                firstFreezeId)
                        .with(asEmployee(7))
                        .contentType("application/json")
                        .content("{\"note\":\"Reviewed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasedBy").value(7));

        assertTrue(freezeService.isFrozen(account.getId()));
        mockMvc.perform(get("/api/accounts/{id}", account.getId()).with(asEmployee(7)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.frozen").value(true))
                .andExpect(jsonPath("$.activeFreezes.length()").value(1))
                .andExpect(jsonPath("$.activeFreezes[0].id").value(secondFreezeId));
        mockMvc.perform(get("/api/accounts/{id}", account.getId()).with(asCustomer(15)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.frozen").value(true))
                .andExpect(jsonPath("$.activeFreezes.length()").value(0));
        assertEquals(2, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE action = 'ACCOUNT_FREEZE_CREATED' AND target_id = ?",
                Integer.class,
                account.getId().toString()));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE action = 'ACCOUNT_FREEZE_RELEASED' AND target_id = ?",
                Integer.class,
                account.getId().toString()));
        assertEquals(2, outboxEventCount("account.frozen", account.getId()));
        assertEquals(0, outboxEventCount("account.unfrozen", account.getId()),
                "the account still has one active freeze, so it is not unfrozen");
    }

    @Test
    void releasingTheLastFreezeWritesAccountUnfrozenEvent() throws Exception {
        LedgerAccount account = createCustomerAccount(15);
        long firstFreezeId = createFreeze(account.getId(), "Manual review");
        long secondFreezeId = createFreeze(account.getId(), "Additional review");

        releaseFreeze(account.getId(), firstFreezeId);
        assertEquals(0, outboxEventCount("account.unfrozen", account.getId()));

        releaseFreeze(account.getId(), secondFreezeId);
        assertFalse(freezeService.isFrozen(account.getId()));
        assertEquals(1, outboxEventCount("account.unfrozen", account.getId()));

        String payload = jdbcTemplate.queryForObject(
                "SELECT payload FROM outbox_events WHERE event_type = 'account.unfrozen' "
                        + "AND JSON_EXTRACT(payload, '$.payload.accountId') = ?",
                String.class,
                account.getId());
        JsonNode event = objectMapper.readTree(payload);
        assertEquals("account_freeze:" + secondFreezeId, event.get("aggregateId").asText());
        assertEquals(2, event.get("aggregateVersion").asLong());
        assertEquals(15, event.get("payload").get("userId").asLong());
        assertEquals("MANUAL", event.get("payload").get("freezeType").asText());
    }

    @Test
    void frozenAccountAcceptsCreditsButRejectsDebits() throws Exception {
        LedgerAccount customer = createCustomerAccount(15);
        LedgerAccount cashVault = systemAccount("CASH_VAULT_MAD");
        createFreeze(customer.getId(), "Manual review");

        postingService.post(draft(
                "DEPOSIT",
                "CASH_DESK",
                "freeze-credit-" + UUID.randomUUID(),
                List.of(
                        line(cashVault, PostingDirection.DEBIT, "10.00"),
                        line(customer, PostingDirection.CREDIT, "10.00"))));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> postingService.post(draft(
                        "WITHDRAWAL",
                        "CASH_DESK",
                        "freeze-debit-" + UUID.randomUUID(),
                        List.of(
                                line(customer, PostingDirection.DEBIT, "1.00"),
                                line(cashVault, PostingDirection.CREDIT, "1.00")))));

        assertEquals(ErrorCode.ACCOUNT_FROZEN, exception.getErrorCode());
        assertEquals(0, new BigDecimal("10.00").compareTo(
                accountRepository.findById(customer.getId()).orElseThrow().getBalance()));
    }

    @Test
    void onlyEmployeeCanCreateManualFreezeAndOnlyAdminCanReleaseNonManualFreeze() throws Exception {
        LedgerAccount account = createCustomerAccount(15);

        mockMvc.perform(post("/api/accounts/{accountId}/freezes", account.getId())
                        .with(asCustomer(15))
                        .contentType("application/json")
                        .content("{\"reason\":\"Manual review\"}"))
                .andExpect(status().isForbidden());

        AccountFreeze fraudFreeze = freezeRepository.saveAndFlush(new AccountFreeze(
                account.getId(),
                FreezeType.FRAUD,
                "Fraud alert",
                "alert-" + UUID.randomUUID(),
                null,
                Instant.now()));
        mockMvc.perform(post(
                                "/api/accounts/{accountId}/freezes/{freezeId}/release",
                                account.getId(),
                                fraudFreeze.getId())
                        .with(asEmployee(7))
                        .contentType("application/json")
                        .content("{\"note\":\"Reviewed\"}"))
                .andExpect(status().isForbidden());
        assertTrue(freezeService.isFrozen(account.getId()));

        mockMvc.perform(post(
                                "/api/accounts/{accountId}/freezes/{freezeId}/release",
                                account.getId(),
                                fraudFreeze.getId())
                        .with(asAdmin(1))
                        .contentType("application/json")
                        .content("{\"note\":\"Alert resolved\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasedBy").value(1));
        assertFalse(freezeService.isFrozen(account.getId()));
    }

    @Test
    void freezeReasonMustNotBeBlank() throws Exception {
        LedgerAccount account = createCustomerAccount(15);

        mockMvc.perform(post("/api/accounts/{accountId}/freezes", account.getId())
                        .with(asEmployee(7))
                        .contentType("application/json")
                        .content("{\"reason\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    private long createFreeze(long accountId, String reason) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/accounts/{accountId}/freezes", accountId)
                        .with(asEmployee(7))
                        .contentType("application/json")
                        .content("{\"reason\":\"%s\"}".formatted(reason)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("MANUAL"))
                .andReturn();
        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        return response.get("id").asLong();
    }

    private void releaseFreeze(long accountId, long freezeId) throws Exception {
        mockMvc.perform(post(
                                "/api/accounts/{accountId}/freezes/{freezeId}/release",
                                accountId,
                                freezeId)
                        .with(asEmployee(7))
                        .contentType("application/json")
                        .content("{\"note\":\"Reviewed\"}"))
                .andExpect(status().isOk());
    }

    private int outboxEventCount(String eventType, long accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = ? "
                        + "AND JSON_EXTRACT(payload, '$.payload.accountId') = ?",
                Integer.class,
                eventType,
                accountId);
    }

    private LedgerAccount createCustomerAccount(long ownerUserId) {
        AccountProduct product = productRepository.findByCode("CURRENT").orElseThrow();
        return accountRepository.saveAndFlush(new LedgerAccount(
                accountNumberGenerator.generateNext(),
                product,
                ownerUserId,
                "Test User.",
                Instant.now()));
    }

    private LedgerAccount systemAccount(String systemCode) {
        return accountRepository.findAll().stream()
                .filter(account -> systemCode.equals(account.getSystemCode()))
                .findFirst()
                .orElseThrow();
    }

    private JournalEntryDraft draft(
            String type,
            String source,
            String sourceRef,
            List<PostingLine> lines) {
        return new JournalEntryDraft(type, source, sourceRef, "MAD", null, lines);
    }

    private PostingLine line(LedgerAccount account, PostingDirection direction, String amount) {
        return new PostingLine(account.getId(), direction, new BigDecimal(amount));
    }
}

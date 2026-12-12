package com.bank.management.ledger.messaging;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asEmployee;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.core.mask.Mask;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.TopologyInitializer;
import com.bank.management.common.web.outbox.OutboxPublisher;
import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.fraud.FraudDecision;
import com.bank.management.ledger.fraud.TestFraudClient;
import com.bank.management.ledger.test.TestAccounts;
import java.math.BigDecimal;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.ResultMatcher;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.3: every event the ledger produces (DESIGN §8.8) really arrives in RabbitMQ, with the
 * routing key and <b>exactly</b> the payload fields of the catalogue (§11). Other services are
 * written against that catalogue, so a missing, renamed or extra field must fail here.
 *
 * <p>The whole way is real: HTTP call → outbox row → publisher → exchange → a temporary queue that
 * receives everything. Really commits, so not @Transactional.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerEventsTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestAccounts testAccounts;

    @Autowired
    private TestFraudClient fraudClient;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private TopologyInitializer topologyInitializer;

    private Queue queue;
    private long aliceId;
    private long bobId;

    @BeforeEach
    void setUp() {
        aliceId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        bobId = aliceId + 1;
        jdbcTemplate.update("DELETE FROM outbox_events");
        topologyInitializer.run(null);
        queue = QueueBuilder.nonDurable("test.ledger-events." + UUID.randomUUID()).exclusive().build();
        amqpAdmin.declareQueue(queue);
        amqpAdmin.declareBinding(BindingBuilder.bind(queue).to(BankingTopology.eventsExchange()).with("#"));
    }

    @AfterEach
    void cleanUp() {
        fraudClient.reset();
        amqpAdmin.deleteQueue(queue.getName());
    }

    @Test
    void accountOpened() throws Exception {
        JsonNode account = call(post("/api/accounts"), asCustomer(aliceId),
                "{\"productCode\":\"CURRENT\"}", status().isCreated());

        assertPublished("account.opened", "account:" + account.get("id").asLong(), Map.of(
                "accountId", account.get("id").asLong(),
                "userId", aliceId,
                "accountNumber", Mask.accountNumber(account.get("accountNumber").asString()),
                "productCode", "CURRENT"));
    }

    @Test
    void accountFrozenThenUnfrozen() throws Exception {
        LedgerAccount account = account(aliceId, "0.00");
        Map<String, Object> payload =
                Map.of("accountId", account.getId(), "userId", aliceId, "freezeType", "MANUAL");

        long freezeId = call(post("/api/accounts/{id}/freezes", account.getId()), asEmployee(7),
                "{\"reason\":\"Manual review\"}", status().isCreated()).get("id").asLong();
        assertPublished("account.frozen", "account_freeze:" + freezeId, payload);

        call(post("/api/accounts/{id}/freezes/{freezeId}/release", account.getId(), freezeId), asEmployee(7),
                "{\"note\":\"Reviewed\"}", status().isOk());
        assertPublished("account.unfrozen", "account_freeze:" + freezeId, payload);
    }

    @Test
    void accountClosed() throws Exception {
        LedgerAccount account = account(aliceId, "0.00");

        call(post("/api/accounts/{id}/close", account.getId()), asCustomer(aliceId), "{}", status().isOk());

        assertPublished("account.closed", "account:" + account.getId(),
                Map.of("accountId", account.getId(), "userId", aliceId));
    }

    @Test
    void cashCompleted() throws Exception {
        LedgerAccount account = account(aliceId, "0.00");

        String reference = call(post("/api/cash/deposits").header("Idempotency-Key", key()), asEmployee(7),
                "{\"accountId\":%d,\"amount\":125.50}".formatted(account.getId()), status().isCreated())
                .get("reference").asString();

        assertPublished("cash.completed", "cash_operation:" + reference, Map.of(
                "operationRef", reference,
                "accountId", account.getId(),
                "userId", aliceId,
                "type", "DEPOSIT",
                "amount", new BigDecimal("125.50"),
                "currency", "MAD"));
    }

    /** Task 4.13: a large operation waits for a second person, and the other employees are told. */
    @Test
    void cashApprovalRequested() throws Exception {
        LedgerAccount account = account(aliceId, "0.00");

        String reference = call(post("/api/cash/deposits").header("Idempotency-Key", key()), asEmployee(7),
                "{\"accountId\":%d,\"amount\":50000.00}".formatted(account.getId()), status().isAccepted())
                .get("reference").asString();

        assertPublished("cash.approval-requested", "cash_operation:" + reference, Map.of(
                "operationRef", reference,
                "accountId", account.getId(),
                "userId", aliceId,
                "requestedBy", 7,
                "type", "DEPOSIT",
                "amount", new BigDecimal("50000.00"),
                "currency", "MAD"));
    }

    @Test
    void transferCompleted() throws Exception {
        LedgerAccount alice = account(aliceId, "500.00");
        LedgerAccount bob = account(bobId, "0.00");

        transfer(alice, bob, "300.10", status().isCreated());

        Map<String, Object> row = transferFrom(alice);
        assertPublished("transfer.completed", "transfer:" + row.get("id"), Map.of(
                "transferRef", row.get("reference"),
                "userId", aliceId,
                "fromAccountId", alice.getId(),
                "toAccountId", bob.getId(),
                "toUserId", bobId,
                "amount", new BigDecimal("300.10"),
                "currency", "MAD",
                "fraudDecision", "ALLOW"));
    }

    /** Also the cancel: it is published as transfer.failed with its own code (§8.8). */
    @Test
    void transferHeldThenCancelled() throws Exception {
        LedgerAccount alice = account(aliceId, "500.00");
        LedgerAccount bob = account(bobId, "0.00");
        fraudClient.setDecision(FraudDecision.REVIEW);

        transfer(alice, bob, "300.10", status().isAccepted());

        Map<String, Object> row = transferFrom(alice);
        assertPublished("transfer.held", "transfer:" + row.get("id"), Map.of(
                "transferRef", row.get("reference"), "userId", aliceId, "holdReason", "FRAUD_REVIEW"));

        call(post("/api/transfers/{id}/cancel", row.get("id")), asCustomer(aliceId), "{}", status().isOk());
        assertPublished("transfer.failed", "transfer:" + row.get("id"),
                failedPayload(row, alice, bob, "300.10", "CANCELLED"));
    }

    @Test
    void transferRejected() throws Exception {
        LedgerAccount alice = account(aliceId, "500.00");
        LedgerAccount bob = account(bobId, "0.00");
        fraudClient.setDecision(FraudDecision.BLOCK);

        transfer(alice, bob, "300.10", status().isUnprocessableContent());

        Map<String, Object> row = transferFrom(alice);
        assertPublished("transfer.rejected", "transfer:" + row.get("id"), Map.of(
                "transferRef", row.get("reference"),
                "userId", aliceId,
                "fromAccountId", alice.getId(),
                "toAccountId", bob.getId(),
                "amount", new BigDecimal("300.10"),
                "currency", "MAD"));
    }

    @Test
    void transferFailed() throws Exception {
        LedgerAccount alice = account(aliceId, "0.00"); // overdraft 1,000: 1,500 is too much
        LedgerAccount bob = account(bobId, "0.00");

        transfer(alice, bob, "1500.00", status().isUnprocessableContent());

        Map<String, Object> row = transferFrom(alice);
        assertPublished("transfer.failed", "transfer:" + row.get("id"),
                failedPayload(row, alice, bob, "1500.00", "INSUFFICIENT_FUNDS"));
    }

    @Test
    void reconciliationFailed() throws Exception {
        LedgerAccount account = account(aliceId, "100.00");
        // Break the books on purpose, and repair them before the after-each reconciliation runs.
        jdbcTemplate.update("UPDATE ledger_accounts SET balance = balance + 1 WHERE id = ?", account.getId());
        long runId;
        try {
            runId = call(post("/api/admin/reconciliation/run"), asAdmin(1), "{}", status().isAccepted())
                    .get("id").asLong();
            // Task 6.11: the run happens in the background. Repair the books only once it is over.
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
            while ("RUNNING".equals(call(get("/api/admin/reconciliation/runs/" + runId), asAdmin(1), "",
                    status().isOk()).get("status").asString())) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("reconciliation run " + runId + " still RUNNING after 30 s");
                }
                Thread.sleep(50);
            }
        } finally {
            jdbcTemplate.update("UPDATE ledger_accounts SET balance = balance - 1 WHERE id = ?", account.getId());
        }

        assertPublished("reconciliation.failed", "reconciliation_run:" + runId,
                Map.of("runId", runId, "mismatchCount", 1));
    }

    /** Publishes what is waiting and checks that exactly this one event comes out of RabbitMQ. */
    private void assertPublished(String eventType, String aggregateId, Map<String, Object> payload) {
        assertThat(publisher.publishPending()).as("events published").isEqualTo(1);
        Message message = rabbitTemplate.receive(queue.getName(), 5_000);
        assertThat(message).as("a %s message", eventType).isNotNull();

        assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo(eventType);
        JsonNode event = objectMapper.readTree(message.getBody());
        assertThat(event.get("eventType").asString()).isEqualTo(eventType);
        assertThat(event.get("eventId").asString()).isEqualTo(message.getMessageProperties().getMessageId());
        assertThat(event.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(event.get("producer").asString()).isEqualTo("ledger-service");
        assertThat(event.get("aggregateId").asString()).isEqualTo(aggregateId);
        assertThat(event.has("aggregateVersion")).isTrue();
        assertThat(event.get("occurredAt").asString()).endsWith("Z");

        // Compared as text and with BigDecimal, so 300.10 arriving as 300.1 is a failure.
        Map<String, Object> envelope = objectMapper.readerFor(new TypeReference<Map<String, Object>>() { })
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readValue(message.getBody());
        assertThat(asText((Map<?, ?>) envelope.get("payload"))).isEqualTo(asText(payload));
    }

    private static Map<String, String> asText(Map<?, ?> values) {
        Map<String, String> text = new TreeMap<>();
        values.forEach((name, value) -> text.put(name.toString(), String.valueOf(value)));
        return text;
    }

    private Map<String, Object> failedPayload(
            Map<String, Object> row, LedgerAccount from, LedgerAccount to, String amount, String code) {
        return Map.of(
                "transferRef", row.get("reference"),
                "userId", aliceId,
                "fromAccountId", from.getId(),
                "toAccountId", to.getId(),
                "amount", new BigDecimal(amount),
                "currency", "MAD",
                "code", code);
    }

    private void transfer(LedgerAccount from, LedgerAccount to, String amount, ResultMatcher expected)
            throws Exception {
        call(post("/api/transfers").header("Idempotency-Key", key()), asCustomer(aliceId),
                "{\"fromAccountId\":%d,\"toAccountNumber\":\"%s\",\"amount\":%s,\"description\":\"Test\"}"
                        .formatted(from.getId(), to.getAccountNumber(), amount),
                expected);
    }

    private Map<String, Object> transferFrom(LedgerAccount account) {
        return jdbcTemplate.queryForMap(
                "SELECT id, reference FROM transfers WHERE from_account_id = ?", account.getId());
    }

    private JsonNode call(
            MockHttpServletRequestBuilder request, RequestPostProcessor user, String body, ResultMatcher expected)
            throws Exception {
        return objectMapper.readTree(mockMvc.perform(request.with(user)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(expected)
                .andReturn().getResponse().getContentAsString());
    }

    private LedgerAccount account(long ownerId, String balance) {
        return testAccounts.aCustomerAccount().ownedBy(ownerId).withBalance(balance).create();
    }

    private static String key() {
        return "test-" + UUID.randomUUID();
    }
}

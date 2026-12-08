package com.bank.management.auth.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.jwt.AccessTokenSubject;
import com.bank.management.auth.jwt.JwtService;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.common.web.messaging.TopologyInitializer;
import com.bank.management.common.web.outbox.OutboxPublisher;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.4: every event auth-service produces (DESIGN §7) really arrives in RabbitMQ, with the
 * routing key and <b>exactly</b> the payload fields of the catalogue (§11). "Exactly" also protects
 * privacy here: a phone number, national ID or password added to an event by mistake fails the test.
 *
 * <p>HTTP call → outbox row → publisher → exchange → a temporary queue, like LedgerEventsTest.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthEventsTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final String PASSWORD = "Correct-Horse-7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private TopologyInitializer topologyInitializer;

    private Queue queue;
    private long adminId;

    @BeforeEach
    void setUp() throws Exception {
        adminId = signup().id(); // a real row: users.kyc_reviewed_by points to it
        jdbcTemplate.update("DELETE FROM outbox_events");
        topologyInitializer.run(null);
        queue = QueueBuilder.nonDurable("test.auth-events." + UUID.randomUUID()).exclusive().build();
        amqpAdmin.declareQueue(queue);
        amqpAdmin.declareBinding(BindingBuilder.bind(queue).to(BankingTopology.eventsExchange()).with("#"));
    }

    @AfterEach
    void cleanUp() {
        amqpAdmin.deleteQueue(queue.getName());
    }

    @Test
    void signupPublishesUserRegistered() throws Exception {
        Customer customer = signup();

        assertPublished("user.registered", customer.id(), Map.of(
                "userId", customer.id(),
                "email", customer.email(),
                "firstName", "Amina",
                "language", "EN",
                "role", "CUSTOMER"));
    }

    @Test
    void newStaffPublishesUserRegistered() throws Exception {
        String email = "staff" + SEQUENCE.incrementAndGet() + "@events.example.com";

        call(post("/api/staff"), adminToken(), Map.of(
                "firstName", "Sara", "lastName", "Idrissi", "email", email, "role", "EMPLOYEE", "language", "FR"),
                status().isCreated());

        long id = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        assertPublished("user.registered", id, Map.of(
                "userId", id, "email", email, "firstName", "Sara", "language", "FR", "role", "EMPLOYEE"));
    }

    @Test
    void profileChangePublishesUserUpdated() throws Exception {
        Customer customer = signedUp();

        call(put("/api/users/me"), customer.token(), Map.of(
                "firstName", "Amal", "lastName", "Benali", "dateOfBirth", "1995-04-12",
                "phone", customer.phone(), "language", "FR"), status().isOk());

        assertPublished("user.updated", customer.id(), Map.of(
                "userId", customer.id(), "email", customer.email(), "firstName", "Amal", "language", "FR",
                "role", "CUSTOMER"));
    }

    /** Both directions: the one that matters most is staff → customer (no more staff notifications). */
    @Test
    void roleChangePublishesUserUpdatedWithTheNewRole() throws Exception {
        Customer customer = signedUp();

        for (String role : List.of("EMPLOYEE", "CUSTOMER")) {
            call(put("/api/users/{id}/role", customer.id()), adminToken(), Map.of("role", role), status().isOk());
            assertPublished("user.updated", customer.id(), Map.of(
                    "userId", customer.id(), "email", customer.email(), "firstName", "Amina", "language", "EN",
                    "role", role));
        }
    }

    /** A refused change (the user already has this role) announces nothing. */
    @Test
    void refusedRoleChangePublishesNothing() throws Exception {
        Customer customer = signedUp();

        call(put("/api/users/{id}/role", customer.id()), adminToken(), Map.of("role", "CUSTOMER"),
                status().isConflict());

        assertThat(publisher.publishPending()).isZero();
    }

    @Test
    void lockAndUnlockPublishUserStatusChanged() throws Exception {
        Customer customer = signedUp();

        call(put("/api/users/{id}/lock", customer.id()), adminToken(), Map.of(), status().isOk());
        assertPublished("user.status-changed", customer.id(),
                Map.of("userId", customer.id(), "oldStatus", "ACTIVE", "newStatus", "LOCKED"));

        call(put("/api/users/{id}/unlock", customer.id()), adminToken(), Map.of(), status().isOk());
        assertPublished("user.status-changed", customer.id(),
                Map.of("userId", customer.id(), "oldStatus", "LOCKED", "newStatus", "ACTIVE"));
    }

    @Test
    void kycRejectionPublishesUserKycChangedWithTheNote() throws Exception {
        Customer customer = signedUp();

        call(put("/api/users/{id}/kyc", customer.id()), adminToken(),
                Map.of("decision", "REJECTED", "note", "Photo illisible, à refaire"), status().isOk());

        assertPublished("user.kyc-changed", customer.id(), Map.of(
                "userId", customer.id(), "kycStatus", "REJECTED", "note", "Photo illisible, à refaire"));
    }

    /** No note: the field is still there, as null, so a consumer always finds the same fields. */
    @Test
    void kycApprovalPublishesUserKycChangedWithoutANote() throws Exception {
        Customer customer = signedUp();

        call(put("/api/users/{id}/kyc", customer.id()), adminToken(), Map.of("decision", "VERIFIED"), status().isOk());

        Map<String, Object> payload = new HashMap<>(Map.of("userId", customer.id(), "kycStatus", "VERIFIED"));
        payload.put("note", null);
        assertPublished("user.kyc-changed", customer.id(), payload);
    }

    @Test
    void passwordChangePublishesUserPasswordChanged() throws Exception {
        Customer customer = signedUp();

        call(post("/auth/change-password"), customer.token(),
                Map.of("currentPassword", PASSWORD, "newPassword", "Another-Horse-8"), status().isOk());

        assertPublished("user.password-changed", customer.id(), Map.of("userId", customer.id()));
    }

    /** Publishes what is waiting and checks that exactly this one event comes out of RabbitMQ. */
    private void assertPublished(String eventType, long userId, Map<String, Object> payload) {
        assertThat(publisher.publishPending()).as("events published").isEqualTo(1);
        Message message = rabbitTemplate.receive(queue.getName(), 5_000);
        assertThat(message).as("a %s message", eventType).isNotNull();
        assertThat(message.getMessageProperties().getReceivedRoutingKey()).isEqualTo(eventType);

        Map<String, Object> event =
                objectMapper.readValue(message.getBody(), new TypeReference<Map<String, Object>>() { });
        assertThat(event)
                .containsEntry("eventType", eventType)
                .containsEntry("eventId", message.getMessageProperties().getMessageId())
                .containsEntry("schemaVersion", 1)
                .containsEntry("producer", "auth-service")
                .containsEntry("aggregateId", "user:" + userId);
        // The user's current version: consumers use it to ignore an older event (§5.5).
        assertThat(((Number) event.get("aggregateVersion")).longValue()).isEqualTo(
                jdbcTemplate.queryForObject("SELECT version FROM users WHERE id = ?", Long.class, userId));
        assertThat(asText((Map<?, ?>) event.get("payload"))).isEqualTo(asText(payload));
    }

    /** As text: JSON gives back an Integer where the test has a Long. */
    private static Map<String, String> asText(Map<?, ?> values) {
        Map<String, String> text = new HashMap<>();
        values.forEach((name, value) -> text.put(name.toString(), String.valueOf(value)));
        return text;
    }

    private record Customer(long id, String email, String phone, String token) {
    }

    /** A customer whose user.registered event is already out of the way. */
    private Customer signedUp() throws Exception {
        Customer customer = signup();
        jdbcTemplate.update("DELETE FROM outbox_events");
        return customer;
    }

    private Customer signup() throws Exception {
        int n = SEQUENCE.incrementAndGet();
        String email = "customer" + n + "@events.example.com";
        String phone = "+2127" + String.format("%08d", n);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", phone);
        body.put("nationalId", "EV" + String.format("%06d", n));
        body.put("dateOfBirth", "1995-04-12");
        body.put("language", "EN");
        JsonNode response = call(post("/auth/signup"), null, body, status().isCreated());
        return new Customer(response.get("user").get("id").asLong(), email, phone,
                response.get("accessToken").asString());
    }

    private String adminToken() {
        return jwtService.issueAccessToken(
                new AccessTokenSubject(adminId, "admin@events.example.com", Set.of("ADMIN"), false)).value();
    }

    private JsonNode call(
            MockHttpServletRequestBuilder request, String token, Map<String, Object> body, ResultMatcher expected)
            throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return objectMapper.readTree(mockMvc.perform(request
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(expected)
                .andReturn().getResponse().getContentAsByteArray());
    }
}

package com.bank.management.notification.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.notification.config.NotificationMessagingConfiguration;
import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.directory.UserProfileEvent;
import com.bank.management.notification.directory.UserStatusChangedEvent;
import com.bank.management.notification.inbox.Notification;
import com.bank.management.notification.inbox.NotificationRepository;
import com.bank.management.notification.inbox.NotificationType;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.13: staff notifications (DESIGN §10), the whole way through RabbitMQ. Each one goes to
 * the right staff, in each person's own language, and to nobody else.
 *
 * <p>The user directory is emptied before each test, so "every employee" is exactly the ones a
 * test creates.
 */
@SpringBootTest
@ActiveProfiles("test")
class StaffNotificationsTest {
    private static final Duration WAIT = Duration.ofSeconds(10);
    /** French puts a narrow no-break space between thousands. */
    private static final String NNBSP = "\u202F";

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserDirectory userDirectory;

    @Autowired
    private NotificationRepository notifications;

    private long nextId;

    @BeforeEach
    void emptyDirectory() {
        jdbcTemplate.update("DELETE FROM user_directory");
        nextId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    @Test
    void newCustomerIsSentToEveryEmployeeToCheck() {
        long karim = user("EMPLOYEE", "EN");
        long sara = user("EMPLOYEE", "FR");
        long admin = user("ADMIN", "EN");
        long disabled = user("EMPLOYEE", "EN");
        disable(disabled);
        long amina = nextId++;

        handled(publish("user.registered", Map.of(
                "userId", amina, "email", "amina@example.com", "firstName", "Amina", "language", "FR",
                "role", "CUSTOMER")));

        assertThat(notificationsOf(karim)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(NotificationType.KYC_TO_REVIEW);
            assertThat(n.getTitle()).isEqualTo("New customer to check");
            assertThat(n.getMessage()).isEqualTo("A new customer, Amina, signed up. Check their identity documents.");
            assertThat(n.getLink()).isEqualTo("/back-office/customers/" + amina);
        });
        assertThat(notificationsOf(sara)).singleElement().satisfies(n -> {
            assertThat(n.getTitle()).isEqualTo("Nouveau client à vérifier");
            assertThat(n.getMessage())
                    .isEqualTo("Un nouveau client, Amina, s'est inscrit. Vérifiez ses pièces d'identité.");
        });
        assertThat(notificationsOf(admin)).as("not the admins' daily work").isEmpty();
        assertThat(notificationsOf(disabled)).as("disabled user").isEmpty();
        assertThat(notificationsOf(amina)).as("the customer only gets the welcome")
                .extracting(Notification::getType).containsExactly(NotificationType.WELCOME);
    }

    /** A new employee, created by an admin, has no documents to check. */
    @Test
    void newEmployeeIsNotAKycToReview() {
        long karim = user("EMPLOYEE", "EN");

        handled(publish("user.registered", Map.of(
                "userId", nextId++, "email", "new@bank.local", "firstName", "Nadia", "language", "EN",
                "role", "EMPLOYEE")));

        assertThat(notificationsOf(karim)).isEmpty();
    }

    /** Four-eyes rule: every employee but the one who entered it, the amount in each one's language. */
    @Test
    void cashApprovalGoesToTheOtherEmployees() {
        long requester = user("EMPLOYEE", "EN");
        long karim = user("EMPLOYEE", "EN");
        long sara = user("EMPLOYEE", "FR");
        long customer = user("CUSTOMER", "EN");

        handled(publish("cash.approval-requested", Map.of(
                "operationRef", "CSH-9", "accountId", 42, "userId", customer, "requestedBy", requester,
                "type", "WITHDRAWAL", "amount", new BigDecimal("50000.00"), "currency", "MAD")));

        assertThat(notificationsOf(requester)).as("can't approve their own").isEmpty();
        assertThat(notificationsOf(customer)).isEmpty();
        assertThat(notificationsOf(karim)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(NotificationType.CASH_APPROVAL_NEEDED);
            assertThat(n.getTitle()).isEqualTo("Cash operation to approve");
            assertThat(n.getMessage()).isEqualTo(
                    "A withdrawal of 50,000.00 MAD needs a second person to approve it within 24 hours. Reference CSH-9.");
            assertThat(n.getLink()).isEqualTo("/back-office/cash/CSH-9");
        });
        assertThat(notificationsOf(sara)).singleElement().extracting(Notification::getMessage).isEqualTo(
                "Un retrait de 50" + NNBSP + "000,00 MAD doit être approuvé par une deuxième personne dans les 24 heures. Référence CSH-9.");
    }

    @Test
    void assignedAlertGoesToTheAssigneeOnly() {
        long assignee = user("EMPLOYEE", "EN");
        long other = user("EMPLOYEE", "EN");

        handled(publish("fraud.alert.assigned", Map.of(
                "alertId", 7, "assignedTo", assignee, "severity", "HIGH", "transferRef", "TRF-1")));

        assertThat(notificationsOf(assignee)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(NotificationType.FRAUD_ALERT_ASSIGNED);
            assertThat(n.getTitle()).isEqualTo("Fraud alert assigned to you");
            assertThat(n.getMessage()).isEqualTo("A HIGH fraud alert (transfer TRF-1) is now yours to review.");
            assertThat(n.getLink()).isEqualTo("/back-office/alerts/7");
        });
        assertThat(notificationsOf(other)).isEmpty();
    }

    @Test
    void failedReconciliationGoesToEveryAdmin() {
        long admin1 = user("ADMIN", "EN");
        long admin2 = user("ADMIN", "FR");
        long employee = user("EMPLOYEE", "EN");

        handled(publish("reconciliation.failed", Map.of("runId", 12, "mismatchCount", 3)));

        assertThat(notificationsOf(admin1)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(NotificationType.RECONCILIATION_FAILED);
            assertThat(n.getTitle()).isEqualTo("Reconciliation failed");
            assertThat(n.getMessage())
                    .isEqualTo("The books do not balance: 3 problem(s) found. Check the reconciliation run.");
            assertThat(n.getLink()).isEqualTo("/back-office/reconciliation/12");
        });
        assertThat(notificationsOf(admin2)).singleElement().extracting(Notification::getTitle)
                .isEqualTo("Échec du rapprochement");
        assertThat(notificationsOf(employee)).isEmpty();
    }

    /** Staff have preferences too: both channels off means nothing for that person only. */
    @Test
    void staffPreferencesApply() {
        long quiet = user("ADMIN", "EN");
        long other = user("ADMIN", "EN");
        jdbcTemplate.update(
                "INSERT INTO notification_preferences (user_id, type, in_app, email) VALUES (?, 'RECONCILIATION_FAILED', FALSE, FALSE)",
                quiet);

        handled(publish("reconciliation.failed", Map.of("runId", 13, "mismatchCount", 1)));

        assertThat(notificationsOf(quiet)).isEmpty();
        assertThat(notificationsOf(other)).hasSize(1);
    }

    private long user(String role, String language) {
        long userId = nextId++;
        userDirectory.applyProfile(new UserProfileEvent(userId, "u" + userId + "@bank.local", "Staff", language, role), 0);
        return userId;
    }

    private void disable(long userId) {
        userDirectory.applyStatus(new UserStatusChangedEvent(userId, "ACTIVE", "DISABLED"), 1);
    }

    private UUID publish(String eventType, Map<String, Object> payload) {
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(UUID.randomUUID(), eventType, 1,
                Instant.now(), "test", "test:" + UUID.randomUUID(), 1, new HashMap<>(payload));
        rabbitTemplate.send(BankingTopology.EVENTS_EXCHANGE, eventType,
                MessageBuilder.withBody(objectMapper.writeValueAsBytes(event))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setMessageId(event.eventId().toString())
                        .build());
        return event.eventId();
    }

    private void handled(UUID eventId) {
        await().atMost(WAIT).until(() -> jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_events WHERE consumer = ? AND event_id = ?",
                Integer.class, NotificationMessagingConfiguration.CONSUMER, eventId.toString()) == 1);
    }

    private List<Notification> notificationsOf(long userId) {
        return notifications.findByUserIdOrderByIdAsc(userId);
    }
}

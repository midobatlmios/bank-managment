package com.bank.management.notification.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.bank.management.common.core.event.EventEnvelope;
import com.bank.management.common.web.messaging.BankingTopology;
import com.bank.management.notification.config.NotificationMessagingConfiguration;
import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.directory.UserProfileEvent;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 4.8: every customer event of the catalogue (§11) makes the right notification, in the
 * user's language, the whole way: banking.events → notification.events → listener → notifications.
 *
 * <p>The texts are written out in full on purpose: a broken template (a missing word, a wrong
 * branch, {@code 300.1} instead of {@code 300.10}) must fail here. Each case uses its own users.
 */
@SpringBootTest
@ActiveProfiles("test")
class NotificationEventsTest {
    private static final Duration WAIT = Duration.ofSeconds(10);
    /** French puts a narrow no-break space between thousands: 1 234,50. */
    private static final String NNBSP = " ";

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

    record Case(String eventType, String language, Map<String, Object> payload,
                NotificationType type, String title, String message, String link) {
        @Override
        public String toString() {
            return eventType + " " + language + " → " + title;
        }
    }

    static Stream<Arguments> cases() {
        return Stream.of(
                // auth-service
                c("user.registered", "EN", Map.of("email", "amina@example.com", "firstName", "Amina", "role", "CUSTOMER"),
                        NotificationType.WELCOME, "Welcome, Amina",
                        "Your space is ready. We are checking your identity documents: you can open an account as soon as they are verified.",
                        "/profile"),
                c("user.registered", "FR", Map.of("email", "amina@example.com", "firstName", "Amina", "role", "CUSTOMER"),
                        NotificationType.WELCOME, "Bienvenue, Amina",
                        "Votre espace est prêt. Nous vérifions vos pièces d'identité : vous pourrez ouvrir un compte dès qu'elles seront validées.",
                        "/profile"),
                c("user.registered", "EN", Map.of("email", "karim@example.com", "firstName", "Karim", "role", "EMPLOYEE"),
                        NotificationType.WELCOME, "Welcome, Karim",
                        "Your staff access is ready. Change your temporary password when you first log in.",
                        "/profile"),
                c("user.updated", "EN", Map.of("email", "amina@example.com", "firstName", "Amina", "role", "CUSTOMER"),
                        NotificationType.PROFILE_UPDATED, "Profile updated",
                        "Your profile details were changed. If you did not do this, contact the bank.", "/profile"),
                c("user.updated", "FR", Map.of("email", "amina@example.com", "firstName", "Amina", "role", "CUSTOMER"),
                        NotificationType.PROFILE_UPDATED, "Profil mis à jour",
                        "Les informations de votre profil ont été modifiées. Si ce n'est pas vous, contactez la banque.",
                        "/profile"),
                c("user.status-changed", "EN", Map.of("oldStatus", "ACTIVE", "newStatus", "LOCKED"),
                        NotificationType.USER_STATUS_CHANGED, "Your access is locked",
                        "You can no longer log in. Contact the bank to find out why.", "/profile"),
                c("user.status-changed", "FR", Map.of("oldStatus", "ACTIVE", "newStatus", "LOCKED"),
                        NotificationType.USER_STATUS_CHANGED, "Votre accès est bloqué",
                        "Vous ne pouvez plus vous connecter. Contactez la banque pour en savoir plus.", "/profile"),
                c("user.status-changed", "EN", Map.of("oldStatus", "LOCKED", "newStatus", "ACTIVE"),
                        NotificationType.USER_STATUS_CHANGED, "Your access is restored", "You can log in again.",
                        "/profile"),
                c("user.kyc-changed", "EN", nullable("kycStatus", "VERIFIED", "note", null),
                        NotificationType.KYC_UPDATED, "Identity verified",
                        "Your identity documents are verified. You can now open an account.", "/profile"),
                c("user.kyc-changed", "FR", Map.of("kycStatus", "REJECTED", "note", "Photo illisible"),
                        NotificationType.KYC_UPDATED, "Identité non vérifiée",
                        "Nous n'avons pas pu vérifier votre identité : Photo illisible", "/profile"),
                c("user.password-changed", "EN", Map.of(),
                        NotificationType.PASSWORD_CHANGED, "Password changed",
                        "Your password was changed. If you did not do this, contact the bank right away.", "/profile"),
                c("user.password-changed", "FR", Map.of(),
                        NotificationType.PASSWORD_CHANGED, "Mot de passe modifié",
                        "Votre mot de passe a été modifié. Si ce n'est pas vous, contactez immédiatement la banque.",
                        "/profile"),

                // ledger-service
                c("account.opened", "EN", Map.of("accountId", 42, "accountNumber", "****1234", "productCode", "CURRENT"),
                        NotificationType.ACCOUNT_OPENED, "Account opened", "Your current account ****1234 is open.",
                        "/accounts/42"),
                c("account.opened", "FR", Map.of("accountId", 42, "accountNumber", "****1234", "productCode", "SAVINGS"),
                        NotificationType.ACCOUNT_OPENED, "Compte ouvert", "Votre compte d'épargne ****1234 est ouvert.",
                        "/accounts/42"),
                c("account.frozen", "EN", Map.of("accountId", 42, "freezeType", "FRAUD"),
                        NotificationType.ACCOUNT_FROZEN, "Account blocked",
                        "Payments from your account are blocked while we check unusual activity.", "/accounts/42"),
                c("account.frozen", "FR", Map.of("accountId", 42, "freezeType", "NEGATIVE_BALANCE"),
                        NotificationType.ACCOUNT_FROZEN, "Compte bloqué",
                        "Les paiements depuis votre compte sont bloqués car son solde est négatif. Alimentez-le pour le débloquer.",
                        "/accounts/42"),
                c("account.frozen", "EN", Map.of("accountId", 42, "freezeType", "MANUAL"),
                        NotificationType.ACCOUNT_FROZEN, "Account blocked",
                        "Payments from your account are blocked by the bank. Contact us to find out why.", "/accounts/42"),
                c("account.unfrozen", "EN", Map.of("accountId", 42, "freezeType", "MANUAL"),
                        NotificationType.ACCOUNT_UNFROZEN, "Block lifted", "A block on your account was lifted.",
                        "/accounts/42"),
                c("account.unfrozen", "FR", Map.of("accountId", 42, "freezeType", "MANUAL"),
                        NotificationType.ACCOUNT_UNFROZEN, "Blocage levé", "Un blocage sur votre compte a été levé.",
                        "/accounts/42"),
                c("account.closed", "EN", Map.of("accountId", 42),
                        NotificationType.ACCOUNT_CLOSED, "Account closed", "Your account is closed.", "/accounts/42"),
                c("account.closed", "FR", Map.of("accountId", 42),
                        NotificationType.ACCOUNT_CLOSED, "Compte clôturé", "Votre compte est clôturé.", "/accounts/42"),
                c("cash.completed", "EN", cash("DEPOSIT", "125.50"),
                        NotificationType.CASH_COMPLETED, "Cash deposit",
                        "125.50 MAD was deposited into your account. Reference CSH-1.", "/accounts/42"),
                c("cash.completed", "FR", cash("WITHDRAWAL", "1234.50"),
                        NotificationType.CASH_COMPLETED, "Retrait d'espèces",
                        "Retrait de 1" + NNBSP + "234,50 MAD de votre compte. Référence CSH-1.", "/accounts/42"),
                c("transfer.held", "EN", Map.of("transferRef", "TRF-1", "holdReason", "FRAUD_REVIEW"),
                        NotificationType.TRANSFER_HELD, "Transfer on hold",
                        "Your transfer TRF-1 is on hold while we check it. We will tell you the outcome.",
                        "/transfers/ref/TRF-1"),
                c("transfer.held", "FR", Map.of("transferRef", "TRF-1", "holdReason", "FRAUD_UNAVAILABLE"),
                        NotificationType.TRANSFER_HELD, "Virement en attente",
                        "Votre virement TRF-1 est en attente : nous n'avons pas pu le vérifier tout de suite. Nous réessaierons bientôt.",
                        "/transfers/ref/TRF-1"),
                c("transfer.rejected", "EN", transfer(Map.of()),
                        NotificationType.TRANSFER_REJECTED, "Transfer refused",
                        "Your transfer of 300.10 MAD was refused by our security check. No money left your account. Reference TRF-1.",
                        "/transfers/ref/TRF-1"),
                c("transfer.rejected", "FR", transfer(Map.of()),
                        NotificationType.TRANSFER_REJECTED, "Virement refusé",
                        "Votre virement de 300,10 MAD a été refusé par notre contrôle de sécurité. Aucun argent n'a quitté votre compte. Référence TRF-1.",
                        "/transfers/ref/TRF-1"),
                c("transfer.failed", "EN", transfer(Map.of("code", "INSUFFICIENT_FUNDS")),
                        NotificationType.TRANSFER_FAILED, "Transfer failed",
                        "Your transfer of 300.10 MAD did not go through: the balance is too low. Reference TRF-1.",
                        "/transfers/ref/TRF-1"),
                c("transfer.failed", "FR", transfer(Map.of("code", "DAILY_LIMIT_EXCEEDED")),
                        NotificationType.TRANSFER_FAILED, "Virement échoué",
                        "Votre virement de 300,10 MAD n'a pas abouti : il dépasse votre plafond journalier. Référence TRF-1.",
                        "/transfers/ref/TRF-1"),
                c("transfer.failed", "FR", transfer(Map.of("code", "CANCELLED")),
                        NotificationType.TRANSFER_FAILED, "Virement annulé",
                        "Vous avez annulé votre virement de 300,10 MAD. Aucun argent n'a quitté votre compte. Référence TRF-1.",
                        "/transfers/ref/TRF-1"),
                c("transfer.failed", "EN", transfer(Map.of("code", "EXPIRED")),
                        NotificationType.TRANSFER_FAILED, "Transfer expired",
                        "Your transfer of 300.10 MAD was on hold too long and was cancelled. No money left your account. Reference TRF-1.",
                        "/transfers/ref/TRF-1"),
                c("transfer.failed", "EN", transfer(Map.of("code", "INTERNAL_ERROR")),
                        NotificationType.TRANSFER_FAILED, "Transfer failed",
                        "Your transfer of 300.10 MAD did not go through: an error occurred. Reference TRF-1.",
                        "/transfers/ref/TRF-1"),

                // fraud-service (Phase 5; the payloads follow the catalogue)
                c("fraud.alert.raised", "EN", Map.of("alertId", 7, "accountId", 42, "transferRef", "TRF-1", "severity", "CRITICAL"),
                        NotificationType.FRAUD_ALERT, "Was this you?",
                        "We noticed unusual activity on your account (transfer TRF-1). Tell us if it was you.", "/alerts/7"),
                c("fraud.alert.raised", "FR", Map.of("alertId", 7, "accountId", 42, "transferRef", "TRF-1", "severity", "CRITICAL"),
                        NotificationType.FRAUD_ALERT, "Est-ce bien vous ?",
                        "Nous avons remarqué une activité inhabituelle sur votre compte (virement TRF-1). Dites-nous si c'était vous.",
                        "/alerts/7"),
                c("fraud.alert.resolved", "EN", Map.of("alertId", 7, "accountId", 42, "transferRef", "TRF-1", "outcome", "FALSE_POSITIVE"),
                        NotificationType.FRAUD_ALERT_RESOLVED, "Alert closed",
                        "We checked the activity on your account: everything is in order.", "/alerts/7"),
                c("fraud.alert.resolved", "FR", Map.of("alertId", 7, "accountId", 42, "transferRef", "TRF-1", "outcome", "CONFIRMED_FRAUD"),
                        NotificationType.FRAUD_ALERT_RESOLVED, "Fraude confirmée",
                        "Nous avons confirmé une fraude sur votre compte. La banque vous contactera pour la suite.",
                        "/alerts/7"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void eventMakesTheRightNotification(Case c) {
        long userId = newUserId();
        knownUser(userId, c.language());
        Map<String, Object> payload = new HashMap<>(c.payload());
        payload.put("userId", userId);
        if (c.eventType().startsWith("user.registered") || c.eventType().startsWith("user.updated")) {
            payload.put("language", c.language());
        }

        handled(publish(c.eventType(), payload));

        assertThat(notificationsOf(userId)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(c.type());
            assertThat(n.getTitle()).isEqualTo(c.title());
            assertThat(n.getMessage()).isEqualTo(c.message());
            assertThat(n.getLink()).isEqualTo(c.link());
            assertThat(n.getReadAt()).isNull();
            assertThat(n.getCreatedAt()).isNotNull();
        });
    }

    /** Both sides are told, each in their own language. */
    @Test
    void transferCompletedTellsTheSenderAndTheReceiver() {
        long sender = newUserId();
        long receiver = newUserId();
        knownUser(sender, "EN");
        knownUser(receiver, "FR");

        handled(publish("transfer.completed", completed(sender, receiver)));

        assertThat(notificationsOf(sender)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(NotificationType.TRANSFER_SENT);
            assertThat(n.getTitle()).isEqualTo("Transfer sent");
            assertThat(n.getMessage()).isEqualTo("Your transfer of 300.10 MAD is done. Reference TRF-1.");
            assertThat(n.getLink()).isEqualTo("/transfers/ref/TRF-1");
        });
        assertThat(notificationsOf(receiver)).singleElement().satisfies(n -> {
            assertThat(n.getType()).isEqualTo(NotificationType.TRANSFER_RECEIVED);
            assertThat(n.getTitle()).isEqualTo("Virement reçu");
            assertThat(n.getMessage()).isEqualTo("Vous avez reçu un virement de 300,10 MAD.");
            // The receiver's account: the transfer page belongs to the sender.
            assertThat(n.getLink()).isEqualTo("/accounts/43");
        });
    }

    @Test
    void transferBetweenOwnAccountsMakesOneNotification() {
        long userId = newUserId();
        knownUser(userId, "FR");

        handled(publish("transfer.completed", completed(userId, userId)));

        assertThat(notificationsOf(userId)).singleElement()
                .extracting(Notification::getType).isEqualTo(NotificationType.TRANSFER_SENT);
    }

    /** No user_directory row yet (events from two services, any order): French. */
    @Test
    void unknownUserGetsFrench() {
        long userId = newUserId();
        Map<String, Object> payload = new HashMap<>(Map.of("accountId", 42));
        payload.put("userId", userId);

        handled(publish("account.closed", payload));

        assertThat(notificationsOf(userId)).singleElement()
                .extracting(Notification::getTitle).isEqualTo("Compte clôturé");
    }

    /** The welcome message uses the language chosen at signup, not the one stored before. */
    @Test
    void registeredUsesTheLanguageItCarries() {
        long userId = newUserId();
        Map<String, Object> payload = new HashMap<>(Map.of(
                "userId", userId, "email", "amina@example.com", "firstName", "Amina", "language", "EN", "role", "CUSTOMER"));

        handled(publish("user.registered", payload));

        assertThat(notificationsOf(userId)).singleElement()
                .extracting(Notification::getTitle).isEqualTo("Welcome, Amina");
    }

    /** Read as a double, this amount would lose its last digits. */
    @Test
    void bigAmountKeepsEveryDigit() {
        long userId = newUserId();
        knownUser(userId, "EN");
        Map<String, Object> payload = transfer(Map.of("code", "INSUFFICIENT_FUNDS"));
        payload.put("amount", new BigDecimal("12345678901234.56"));
        payload.put("userId", userId);

        handled(publish("transfer.failed", payload));

        assertThat(notificationsOf(userId)).singleElement().extracting(Notification::getMessage)
                .isEqualTo("Your transfer of 12,345,678,901,234.56 MAD did not go through: the balance is too low. Reference TRF-1.");
    }

    private static Arguments c(String eventType, String language, Map<String, Object> payload,
                               NotificationType type, String title, String message, String link) {
        return Arguments.of(new Case(eventType, language, payload, type, title, message, link));
    }

    private static Map<String, Object> cash(String type, String amount) {
        return Map.of("operationRef", "CSH-1", "accountId", 42, "type", type,
                "amount", new BigDecimal(amount), "currency", "MAD");
    }

    private static Map<String, Object> transfer(Map<String, Object> extra) {
        Map<String, Object> payload = new HashMap<>(Map.of("transferRef", "TRF-1", "fromAccountId", 42,
                "toAccountId", 43, "amount", new BigDecimal("300.10"), "currency", "MAD"));
        payload.putAll(extra);
        return payload;
    }

    private static Map<String, Object> completed(long sender, long receiver) {
        Map<String, Object> payload = transfer(Map.of("toUserId", receiver, "fraudDecision", "ALLOW"));
        payload.put("userId", sender);
        return payload;
    }

    private static Map<String, Object> nullable(String name1, Object value1, String name2, Object value2) {
        Map<String, Object> values = new HashMap<>();
        values.put(name1, value1);
        values.put(name2, value2);
        return values;
    }

    private void knownUser(long userId, String language) {
        userDirectory.applyProfile(new UserProfileEvent(userId, "u" + userId + "@example.com", "Amina", language, "CUSTOMER"), 0);
    }

    private long newUserId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    /** Version 1: newer than the row knownUser stored (version 0). */
    private UUID publish(String eventType, Map<String, Object> payload) {
        EventEnvelope<Map<String, Object>> event = new EventEnvelope<>(UUID.randomUUID(), eventType, 1,
                Instant.now(), "test", "test:" + payload.get("userId"), 1, payload);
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

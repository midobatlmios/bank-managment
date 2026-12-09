package com.bank.management.notification.email;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.directory.UserProfileEvent;
import com.bank.management.notification.inbox.Notification;
import com.bank.management.notification.inbox.NotificationRepository;
import com.bank.management.notification.inbox.NotificationType;
import com.bank.management.notification.inbox.NotificationWriter;
import com.bank.management.notification.preferences.Channels;
import com.bank.management.notification.preferences.NotificationPreferences;
import com.bank.management.notification.test.FakeEmailSender;
import com.bank.management.notification.test.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 4.11 (DESIGN §10): a notification with email on gets an {@code email_deliveries} row, and the
 * job sends it, retries it, or gives up after 3 tries. The clock is pinned, so "4 minutes later" is
 * one line. Each test uses its own user and address: the job sees every row in the table.
 */
@SpringBootTest
@ActiveProfiles("test")
class EmailDeliveryJobTest {
    private static final Instant NOON = Instant.parse("2026-12-09T12:00:00Z");

    @Autowired
    private NotificationWriter writer;

    @Autowired
    private UserDirectory userDirectory;

    @Autowired
    private NotificationPreferences preferences;

    @Autowired
    private NotificationRepository notifications;

    @Autowired
    private EmailDeliveryRepository deliveries;

    @Autowired
    private EmailDeliveryJob job;

    @Autowired
    private FakeEmailSender sender;

    @Autowired
    private TestClock clock;

    private long userId;
    private String email;

    @BeforeEach
    void knownUser() {
        clock.pinAt(NOON);
        userId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        email = "user" + userId + "@example.com";
        userDirectory.applyProfile(new UserProfileEvent(userId, email, "Sara", "EN", "CUSTOMER"), 1);
    }

    @Test
    void emailIsWaitingRightAfterTheNotification() {
        Notification notification = write();

        EmailDelivery delivery = deliveryOf(notification);
        assertThat(delivery.getToEmail()).isEqualTo(email);
        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(NOON);
        assertThat(sender.triedFor(email)).as("nothing is sent while the event is handled").isEmpty();
    }

    @Test
    void jobSendsTheNotificationAsAnEmail() {
        Notification notification = write();

        job.run();

        assertThat(sender.triedFor(email)).singleElement().satisfies(message -> {
            assertThat(message.subject()).isEqualTo(notification.getTitle());
            assertThat(message.text())
                    .startsWith(notification.getMessage())
                    .endsWith("http://localhost:5173/accounts/42");
        });
        EmailDelivery delivery = deliveryOf(notification);
        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.SENT);
        assertThat(delivery.getAttempts()).isEqualTo(1);
    }

    @Test
    void aSentEmailIsNeverSentAgain() {
        write();
        job.run();

        clock.advance(Duration.ofHours(1));
        job.run();

        assertThat(sender.triedFor(email)).hasSize(1);
    }

    /** The "Done when" of task 4.11: a sender that always fails → FAILED after 3 tries. */
    @Test
    void failingSenderEndsFailedAfterThreeTries() {
        sender.failFor(email);
        Notification notification = write();

        job.run();
        assertThat(deliveryOf(notification).getStatus()).isEqualTo(EmailDeliveryStatus.PENDING);
        assertThat(deliveryOf(notification).getNextAttemptAt()).isEqualTo(NOON.plus(Duration.ofMinutes(1)));

        job.run();
        assertThat(sender.triedFor(email)).as("not before the wait is over").hasSize(1);

        clock.advance(Duration.ofMinutes(1));
        job.run();
        assertThat(sender.triedFor(email)).hasSize(2);

        clock.advance(Duration.ofMinutes(4));
        job.run();

        EmailDelivery delivery = deliveryOf(notification);
        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.FAILED);
        assertThat(delivery.getAttempts()).isEqualTo(3);
        assertThat(delivery.getLastError()).contains("SMTP server not answering");

        clock.advance(Duration.ofDays(1));
        job.run();
        assertThat(sender.triedFor(email)).as("given up for good").hasSize(3);
        assertThat(notifications.findById(notification.getId()))
                .as("the in-app copy always stays")
                .hasValueSatisfying(n -> assertThat(n.isInApp()).isTrue());
    }

    @Test
    void aServerBackInTimeSendsOnTheRetry() {
        sender.failFor(email);
        Notification notification = write();
        job.run();

        sender.stopFailingFor(email);
        clock.advance(Duration.ofMinutes(1));
        job.run();

        assertThat(deliveryOf(notification).getStatus()).isEqualTo(EmailDeliveryStatus.SENT);
        assertThat(deliveryOf(notification).getAttempts()).isEqualTo(2);
        assertThat(deliveryOf(notification).getLastError()).isNull();
    }

    /** One broken address must not stop the emails behind it. */
    @Test
    void oneFailureDoesNotBlockTheOthers() {
        sender.failFor(email);
        write();
        long otherUser = userId + 1;
        String otherEmail = "user" + otherUser + "@example.com";
        userDirectory.applyProfile(new UserProfileEvent(otherUser, otherEmail, "Omar", "FR", "CUSTOMER"), 1);
        writer.write(otherUser, NotificationType.ACCOUNT_OPENED, Map.of(), "/accounts/43");

        job.run();

        assertThat(sender.triedFor(otherEmail)).hasSize(1);
    }

    @Test
    void emailOffMeansNoEmail() {
        preferences.set(userId, NotificationType.ACCOUNT_OPENED, new Channels(true, false));

        Notification notification = write();

        assertThat(deliveries.findByNotificationId(notification.getId())).isEmpty();
    }

    /** An event that came before user.registered: no address yet, so in-app only. */
    @Test
    void unknownUserGetsNoEmail() {
        long stranger = userId + 2;

        Notification notification =
                writer.write(stranger, NotificationType.ACCOUNT_OPENED, Map.of(), "/accounts/44").orElseThrow();

        assertThat(deliveries.findByNotificationId(notification.getId())).isEmpty();
    }

    private Notification write() {
        return writer.write(userId, NotificationType.ACCOUNT_OPENED,
                Map.of("accountNumber", "127001000000123", "productCode", "CURRENT"), "/accounts/42").orElseThrow();
    }

    private EmailDelivery deliveryOf(Notification notification) {
        return deliveries.findByNotificationId(notification.getId()).orElseThrow();
    }
}

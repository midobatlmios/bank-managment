package com.bank.management.notification.preferences;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.notification.inbox.Notification;
import com.bank.management.notification.inbox.NotificationRepository;
import com.bank.management.notification.inbox.NotificationType;
import com.bank.management.notification.inbox.NotificationWriter;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Task 4.9: what a preference changes when a notification is written (DESIGN §10). */
@SpringBootTest
@ActiveProfiles("test")
class PreferencesAppliedTest {
    @Autowired
    private NotificationWriter writer;

    @Autowired
    private NotificationPreferences preferences;

    @Autowired
    private NotificationRepository notifications;

    private long userId;

    @BeforeEach
    void newUser() {
        userId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    @Test
    void noPreferenceMeansShownInTheInbox() {
        assertThat(write()).hasValueSatisfying(n -> assertThat(n.isInApp()).isTrue());
    }

    /** Still written: the email (task 4.11) points to it. Just not in the inbox. */
    @Test
    void emailOnlyIsWrittenButNotShown() {
        preferences.set(userId, NotificationType.ACCOUNT_CLOSED, new Channels(false, true));

        assertThat(write()).hasValueSatisfying(n -> assertThat(n.isInApp()).isFalse());
    }

    @Test
    void bothOffWritesNothing() {
        preferences.set(userId, NotificationType.ACCOUNT_CLOSED, new Channels(false, false));

        assertThat(write()).isEmpty();
        assertThat(notifications.findByUserIdOrderByIdAsc(userId)).isEmpty();
    }

    /** Preferences are per type: turning one off leaves the others alone. */
    @Test
    void otherTypesAreNotAffected() {
        preferences.set(userId, NotificationType.ACCOUNT_OPENED, new Channels(false, false));

        assertThat(write()).isPresent();
    }

    private java.util.Optional<Notification> write() {
        return writer.write(userId, NotificationType.ACCOUNT_CLOSED, Map.of(), "/accounts/1");
    }
}

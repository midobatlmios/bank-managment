package com.bank.management.notification.inbox;

import com.bank.management.notification.directory.DirectoryUser;
import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.email.EmailDeliveries;
import com.bank.management.notification.preferences.Channels;
import com.bank.management.notification.preferences.NotificationPreferences;
import com.bank.management.notification.stream.UnreadCountChanged;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Writes one notification for one user, in that user's language (DESIGN §10).
 *
 * <p>The language comes from our {@link UserDirectory}, never from another service: notification-
 * service makes no synchronous calls. A user we don't know yet gets the default language.
 *
 * <p>The user's preferences are applied <b>now</b>, when the event is handled (DESIGN §10): both
 * channels off → nothing is written; in-app off → the row is written (an email will point to it)
 * but kept out of the inbox.
 *
 * <p>Email on → an {@code email_deliveries} row is written too, in the same transaction, and
 * {@code EmailDeliveryJob} sends it later (task 4.11). We need the user's address for that: a user
 * we don't know yet (an event that came before {@code user.registered}) gets no email, only the
 * in-app copy.
 *
 * <p>In-app on → the user's open live streams get the new unread count, after the commit (task 4.12).
 */
@Service
public class NotificationWriter {
    private static final Logger log = LoggerFactory.getLogger(NotificationWriter.class);

    private final UserDirectory userDirectory;
    private final NotificationTemplates templates;
    private final NotificationRepository repository;
    private final NotificationPreferences preferences;
    private final EmailDeliveries emailDeliveries;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public NotificationWriter(
            UserDirectory userDirectory,
            NotificationTemplates templates,
            NotificationRepository repository,
            NotificationPreferences preferences,
            EmailDeliveries emailDeliveries,
            ApplicationEventPublisher events,
            Clock clock) {
        this.userDirectory = userDirectory;
        this.templates = templates;
        this.repository = repository;
        this.preferences = preferences;
        this.emailDeliveries = emailDeliveries;
        this.events = events;
        this.clock = clock;
    }

    /**
     * @param values builds the template's values for the language, because some of them depend on
     *               it (an amount is {@code 1 234,50 MAD} in French)
     * @return the notification, or empty if the user turned off both channels for this type
     */
    public Optional<Notification> write(
            long userId,
            NotificationType type,
            Function<NotificationLanguage, Map<String, ?>> values,
            String link) {
        Channels channels = preferences.channelsFor(userId, type);
        if (channels.none()) {
            return Optional.empty();
        }
        Optional<DirectoryUser> user = userDirectory.find(userId);
        NotificationLanguage language = NotificationLanguage.of(user.map(DirectoryUser::language).orElse(null));
        RenderedText text = templates.render(type, language, values.apply(language));
        Notification notification = repository.save(
                new Notification(userId, type, text, link, channels.inApp(), Instant.now(clock)));
        if (channels.inApp()) {
            // The open pages get the new count once this transaction commits (task 4.12).
            events.publishEvent(new UnreadCountChanged(userId));
        }
        if (channels.email()) {
            Optional<String> email = user.map(DirectoryUser::email);
            if (email.isPresent()) {
                emailDeliveries.schedule(notification, email.get());
            } else {
                log.info("No email address yet for user {}: {} notification {} is in-app only",
                        userId, type, notification.getId());
            }
        }
        return Optional.of(notification);
    }

    public Optional<Notification> write(long userId, NotificationType type, Map<String, ?> values, String link) {
        return write(userId, type, language -> values, link);
    }
}

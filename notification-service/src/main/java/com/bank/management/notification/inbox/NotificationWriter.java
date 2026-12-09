package com.bank.management.notification.inbox;

import com.bank.management.notification.directory.DirectoryUser;
import com.bank.management.notification.directory.UserDirectory;
import com.bank.management.notification.preferences.Channels;
import com.bank.management.notification.preferences.NotificationPreferences;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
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
 */
@Service
public class NotificationWriter {
    private final UserDirectory userDirectory;
    private final NotificationTemplates templates;
    private final NotificationRepository repository;
    private final NotificationPreferences preferences;
    private final Clock clock;

    public NotificationWriter(
            UserDirectory userDirectory,
            NotificationTemplates templates,
            NotificationRepository repository,
            NotificationPreferences preferences,
            Clock clock) {
        this.userDirectory = userDirectory;
        this.templates = templates;
        this.repository = repository;
        this.preferences = preferences;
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
        NotificationLanguage language = NotificationLanguage.of(
                userDirectory.find(userId).map(DirectoryUser::language).orElse(null));
        RenderedText text = templates.render(type, language, values.apply(language));
        return Optional.of(repository.save(
                new Notification(userId, type, text, link, channels.inApp(), Instant.now(clock))));
    }

    public Optional<Notification> write(long userId, NotificationType type, Map<String, ?> values, String link) {
        return write(userId, type, language -> values, link);
    }
}

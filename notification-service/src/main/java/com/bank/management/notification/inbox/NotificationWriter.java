package com.bank.management.notification.inbox;

import com.bank.management.notification.directory.DirectoryUser;
import com.bank.management.notification.directory.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Service;

/**
 * Writes one notification for one user, in that user's language (DESIGN §10).
 *
 * <p>The language comes from our {@link UserDirectory}, never from another service: notification-
 * service makes no synchronous calls. A user we don't know yet gets the default language.
 */
@Service
public class NotificationWriter {
    private final UserDirectory userDirectory;
    private final NotificationTemplates templates;
    private final NotificationRepository repository;
    private final Clock clock;

    public NotificationWriter(
            UserDirectory userDirectory,
            NotificationTemplates templates,
            NotificationRepository repository,
            Clock clock) {
        this.userDirectory = userDirectory;
        this.templates = templates;
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * @param values builds the template's values for the language, because some of them depend on
     *               it (an amount is {@code 1 234,50 MAD} in French)
     */
    public Notification write(
            long userId,
            NotificationType type,
            Function<NotificationLanguage, Map<String, ?>> values,
            String link) {
        NotificationLanguage language = NotificationLanguage.of(
                userDirectory.find(userId).map(DirectoryUser::language).orElse(null));
        RenderedText text = templates.render(type, language, values.apply(language));
        return repository.save(new Notification(userId, type, text, link, Instant.now(clock)));
    }

    public Notification write(long userId, NotificationType type, Map<String, ?> values, String link) {
        return write(userId, type, language -> values, link);
    }
}

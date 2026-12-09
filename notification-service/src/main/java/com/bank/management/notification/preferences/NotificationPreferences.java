package com.bank.management.notification.preferences;

import com.bank.management.notification.inbox.NotificationType;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The {@code notification_preferences} table (DESIGN §10). It holds <b>only what a user changed</b>:
 * no row means both channels are on. So a new type, or a new user, needs no row at all, and the
 * table stays small.
 */
@Repository
public class NotificationPreferences {
    private final JdbcTemplate jdbcTemplate;

    public NotificationPreferences(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Channels channelsFor(long userId, NotificationType type) {
        return jdbcTemplate.query(
                        "SELECT in_app, email FROM notification_preferences WHERE user_id = ? AND type = ?",
                        (row, index) -> new Channels(row.getBoolean("in_app"), row.getBoolean("email")),
                        userId, type.name())
                .stream()
                .findFirst()
                .orElse(Channels.BOTH);
    }

    /** Every type, in the enum's order, with the default where the user changed nothing. */
    public Map<NotificationType, Channels> allFor(long userId) {
        Map<NotificationType, Channels> all = new EnumMap<>(NotificationType.class);
        for (NotificationType type : NotificationType.values()) {
            all.put(type, Channels.BOTH);
        }
        jdbcTemplate.query(
                "SELECT type, in_app, email FROM notification_preferences WHERE user_id = ?",
                row -> {
                    // A type removed from the code may still have rows: ignore them.
                    for (NotificationType type : NotificationType.values()) {
                        if (type.name().equals(row.getString("type"))) {
                            all.put(type, new Channels(row.getBoolean("in_app"), row.getBoolean("email")));
                        }
                    }
                },
                userId);
        return all;
    }

    /**
     * Both on → delete the row (back to the default). Otherwise insert or update it, in one statement
     * (same reason as in UserDirectory: no gap between "is there a row?" and "insert it").
     */
    public void set(long userId, NotificationType type, Channels channels) {
        if (channels.equals(Channels.BOTH)) {
            jdbcTemplate.update("DELETE FROM notification_preferences WHERE user_id = ? AND type = ?",
                    userId, type.name());
            return;
        }
        jdbcTemplate.update(
                """
                INSERT INTO notification_preferences (user_id, type, in_app, email)
                VALUES (?, ?, ?, ?) AS incoming
                ON DUPLICATE KEY UPDATE in_app = incoming.in_app, email = incoming.email
                """,
                userId, type.name(), channels.inApp(), channels.email());
    }
}

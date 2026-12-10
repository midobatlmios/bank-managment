package com.bank.management.notification.directory;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Our copy of what we need about each user (DESIGN §10), kept up to date from {@code user.*} events.
 *
 * <p><b>Out of order is normal.</b> Delivery is at least once and a retried event can come after a
 * newer one, so each change carries the user's version, and an older one is ignored. There are two
 * versions, one per group of fields, because each event carries only its own fields: a status
 * change must not hide an older profile change that arrives after it.
 *
 * <p><b>One statement per event</b>: {@code INSERT … ON DUPLICATE KEY UPDATE}, an "upsert". It
 * creates the row if the user is new and otherwise updates it, atomically. The other way, "SELECT
 * then INSERT or UPDATE", has a gap: two first events for the same new user would both see no row
 * and both try to insert it.
 *
 * <p>In each update, MySQL applies the assignments <b>left to right</b>, and a later one sees the new
 * value of an earlier one. So the version is assigned <b>last</b>: every {@code IF} before it still
 * compares with the old version.
 */
@Repository
public class UserDirectory {
    private final JdbcTemplate jdbcTemplate;

    public UserDirectory(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** {@code user.registered} / {@code user.updated}: email, name, language and role. */
    public void applyProfile(UserProfileEvent profile, long version) {
        jdbcTemplate.update(
                """
                INSERT INTO user_directory (user_id, email, first_name, language, role, aggregate_version)
                VALUES (?, ?, ?, ?, ?, ?) AS incoming
                ON DUPLICATE KEY UPDATE
                    email      = IF(incoming.aggregate_version > user_directory.aggregate_version,
                                    incoming.email, user_directory.email),
                    first_name = IF(incoming.aggregate_version > user_directory.aggregate_version,
                                    incoming.first_name, user_directory.first_name),
                    language   = IF(incoming.aggregate_version > user_directory.aggregate_version,
                                    incoming.language, user_directory.language),
                    role       = IF(incoming.aggregate_version > user_directory.aggregate_version,
                                    incoming.role, user_directory.role),
                    aggregate_version = GREATEST(user_directory.aggregate_version, incoming.aggregate_version)
                """,
                profile.userId(),
                profile.email(),
                profile.firstName(),
                profile.language(),
                profile.role(),
                version);
    }

    /**
     * {@code user.status-changed}: the status only. A new row gets the table's defaults for the rest
     * (profile unknown, version -1), so the profile event, whenever it comes, is applied.
     */
    public void applyStatus(UserStatusChangedEvent change, long version) {
        jdbcTemplate.update(
                """
                INSERT INTO user_directory (user_id, status, status_version)
                VALUES (?, ?, ?) AS incoming
                ON DUPLICATE KEY UPDATE
                    status         = IF(incoming.status_version > user_directory.status_version,
                                        incoming.status, user_directory.status),
                    status_version = GREATEST(user_directory.status_version, incoming.status_version)
                """,
                change.userId(),
                change.newStatus(),
                version);
    }

    /**
     * Who gets a staff notification or a broadcast (task 4.13): every user with this role, or every
     * user we know when {@code role} is null. {@code DISABLED} users are left out. A user whose
     * profile event hasn't come yet has no role, so only an "everyone" broadcast reaches them.
     *
     * <p>Read from our own copy, never from auth-service: notification-service makes no
     * synchronous calls (§10). The index {@code (role, status)} serves the role filter.
     */
    public List<Long> recipients(String role) {
        if (role == null) {
            return jdbcTemplate.queryForList(
                    "SELECT user_id FROM user_directory WHERE status <> 'DISABLED' ORDER BY user_id",
                    Long.class);
        }
        return jdbcTemplate.queryForList(
                "SELECT user_id FROM user_directory WHERE role = ? AND status <> 'DISABLED' ORDER BY user_id",
                Long.class, role);
    }

    public Optional<DirectoryUser> find(long userId) {
        return jdbcTemplate.query(
                        """
                        SELECT user_id, email, first_name, language, role, status
                        FROM user_directory WHERE user_id = ?
                        """,
                        (row, index) -> new DirectoryUser(
                                row.getLong("user_id"),
                                row.getString("email"),
                                row.getString("first_name"),
                                row.getString("language"),
                                row.getString("role"),
                                row.getString("status")),
                        userId)
                .stream()
                .findFirst();
    }
}

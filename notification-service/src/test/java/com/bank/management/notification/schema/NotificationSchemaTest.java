package com.bank.management.notification.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 4.5: the migration builds the schema of DESIGN §10, and the database itself enforces the rules
 * that must never be broken, even if the Java code has a bug. Every test is rolled back.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class NotificationSchemaTest {
    private static final Instant NOON = Instant.parse("2026-01-01T12:00:00Z");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void migrationsCreateEveryTable() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class);

        assertThat(tables).containsExactlyInAnyOrder(
                "user_directory", "notifications", "email_deliveries", "notification_preferences",
                "processed_events", "shedlock", "flyway_schema_history");
    }

    @Test
    void userDirectoryRefusesUnknownValues() {
        insertUser(1, "FR", "CUSTOMER");

        assertCheckViolated("chk_user_directory_language", () -> insertUser(2, "ES", "CUSTOMER"));
        assertCheckViolated("chk_user_directory_role", () -> insertUser(3, "EN", "SUPERUSER"));
        assertCheckViolated("chk_user_directory_status",
                () -> jdbcTemplate.update("UPDATE user_directory SET status = 'BANNED' WHERE user_id = 1"));
        assertThatThrownBy(() -> insertUser(1, "EN", "ADMIN")).isInstanceOf(DuplicateKeyException.class);
    }

    /** Events from two services can arrive in any order, so this must not need a user_directory row. */
    @Test
    void notificationCanComeBeforeItsUserIsKnown() {
        assertThatCode(() -> insertNotification(999)).doesNotThrowAnyException();
    }

    @Test
    void newEmailDeliveryIsPendingWithNoAttempts() {
        long notificationId = insertNotification(1);
        insertEmail(notificationId);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, attempts FROM email_deliveries WHERE notification_id = ?", notificationId);
        assertThat(row).containsEntry("status", "PENDING").containsEntry("attempts", 0);
    }

    @Test
    void oneNotificationHasAtMostOneEmail() {
        long notificationId = insertNotification(1);
        insertEmail(notificationId);

        assertThatThrownBy(() -> insertEmail(notificationId)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> insertEmail(999_999)).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** The 90-day cleanup deletes notifications; their emails must not block it or stay behind. */
    @Test
    void deletingANotificationDeletesItsEmail() {
        long notificationId = insertNotification(1);
        insertEmail(notificationId);

        jdbcTemplate.update("DELETE FROM notifications WHERE id = ?", notificationId);

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_deliveries", Integer.class)).isZero();
    }

    @Test
    void oneUserHasOnePreferencePerType() {
        insertPreference(1, "TRANSFER_COMPLETED", true, false);
        insertPreference(2, "TRANSFER_COMPLETED", true, false);

        assertThatThrownBy(() -> insertPreference(1, "TRANSFER_COMPLETED", true, true))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PASSWORD_CHANGED", "FRAUD_ALERT", "ACCOUNT_FROZEN"})
    void securityTypesKeepAtLeastOneChannel(String type) {
        assertCheckViolated("chk_notification_preferences_security", () -> insertPreference(1, type, false, false));

        assertThatCode(() -> insertPreference(1, type, true, false)).doesNotThrowAnyException();
        assertThatCode(() -> insertPreference(2, type, false, true)).doesNotThrowAnyException();
    }

    @Test
    void otherTypesCanBeSwitchedOffCompletely() {
        assertThatCode(() -> insertPreference(1, "TRANSFER_COMPLETED", false, false)).doesNotThrowAnyException();
    }

    /** Also checks the time zone (DESIGN §17): 12:00 UTC is stored as 12:00, not as Morocco's 13:00. */
    @Test
    void eachConsumerProcessesAnEventOnce() {
        String eventId = UUID.randomUUID().toString();
        insertProcessed("directory", eventId);
        insertProcessed("other-consumer", eventId);

        assertThatThrownBy(() -> insertProcessed("directory", eventId)).isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbcTemplate.queryForList(
                "SELECT DISTINCT DATE_FORMAT(processed_at, '%Y-%m-%d %H:%i') FROM processed_events", String.class))
                .containsExactly("2026-01-01 12:00");
    }

    /** Spring doesn't translate MySQL's CHECK error, so look for the name of the rule that stopped the row. */
    private static void assertCheckViolated(String constraint, ThrowingCallable statement) {
        assertThatThrownBy(statement)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Check constraint '" + constraint + "' is violated");
    }

    private void insertUser(long userId, String language, String role) {
        jdbcTemplate.update("""
                INSERT INTO user_directory (user_id, email, first_name, language, role, aggregate_version)
                VALUES (?, 'user@example.com', 'Amina', ?, ?, 0)
                """, userId, language, role);
    }

    private long insertNotification(long userId) {
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, type, title, message, created_at)
                VALUES (?, 'TRANSFER_COMPLETED', 'Transfer sent', 'Your transfer was sent', ?)
                """, userId, Timestamp.from(NOON));
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void insertEmail(long notificationId) {
        jdbcTemplate.update("""
                INSERT INTO email_deliveries (notification_id, to_email, next_attempt_at)
                VALUES (?, 'user@example.com', ?)
                """, notificationId, Timestamp.from(NOON));
    }

    private void insertPreference(long userId, String type, boolean inApp, boolean email) {
        jdbcTemplate.update("INSERT INTO notification_preferences (user_id, type, in_app, email) VALUES (?, ?, ?, ?)",
                userId, type, inApp, email);
    }

    private void insertProcessed(String consumer, String eventId) {
        jdbcTemplate.update("INSERT INTO processed_events (consumer, event_id, processed_at) VALUES (?, ?, ?)",
                consumer, eventId, Timestamp.from(NOON));
    }
}

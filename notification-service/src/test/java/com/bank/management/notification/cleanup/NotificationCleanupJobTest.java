package com.bank.management.notification.cleanup;

import static org.assertj.core.api.Assertions.assertThat;

import com.bank.management.notification.test.TestClock;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 4.13: notifications older than 90 days are deleted (DESIGN §10), with their emails, in
 * batches. The clock is pinned, so "90 days ago" is an exact moment.
 */
@SpringBootTest
@ActiveProfiles("test")
class NotificationCleanupJobTest {
    private static final Instant NOW = Instant.parse("2026-12-10T03:30:00Z");

    @Autowired
    private NotificationCleanupJob job;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestClock clock;

    @BeforeEach
    void emptyTable() {
        jdbcTemplate.update("DELETE FROM notifications");
        clock.pinAt(NOW);
    }

    /** The "Done when" of task 4.13. Read or not doesn't matter: only the age does. */
    @Test
    void deletesOnlyWhatIsOlderThan90Days() {
        long old = notification(NOW.minus(Duration.ofDays(91)), true);
        long oldUnread = notification(NOW.minus(Duration.ofDays(200)), false);
        long justOld = notification(NOW.minus(Duration.ofDays(90)).minusMillis(1), false);
        long exactly90 = notification(NOW.minus(Duration.ofDays(90)), false);
        long recent = notification(NOW.minus(Duration.ofDays(89)), false);

        assertThat(job.run()).isEqualTo(3);

        assertThat(remaining()).containsExactlyInAnyOrder(exactly90, recent).doesNotContain(old, oldUnread, justOld);
    }

    /** Its email row goes with it (ON DELETE CASCADE): no delivery left pointing at nothing. */
    @Test
    void emailDeliveriesGoWithTheirNotification() {
        long old = notification(NOW.minus(Duration.ofDays(120)), false);
        long recent = notification(NOW.minus(Duration.ofDays(1)), false);
        delivery(old);
        delivery(recent);

        job.run();

        assertThat(jdbcTemplate.queryForList("SELECT notification_id FROM email_deliveries", Long.class))
                .containsExactly(recent);
    }

    /** More than one batch: the loop goes on until a batch comes back short. */
    @Test
    void deletesEveryBatch() {
        int count = NotificationCleanupJob.BATCH_SIZE * 2 + 500;
        Timestamp createdAt = Timestamp.from(NOW.minus(Duration.ofDays(100)));
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(new Object[] {createdAt});
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO notifications (user_id, type, title, message, in_app, created_at) VALUES (1, 'BROADCAST', 'T', 'M', TRUE, ?)",
                rows);
        long recent = notification(NOW, false);

        assertThat(job.run()).isEqualTo(count);
        assertThat(remaining()).containsExactly(recent);
        assertThat(job.run()).as("nothing left to do").isZero();
    }

    /** The new id from the driver: LAST_INSERT_ID() would be per connection, and the pool may switch. */
    private long notification(Instant createdAt, boolean read) {
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement insert = connection.prepareStatement(
                    """
                    INSERT INTO notifications (user_id, type, title, message, in_app, read_at, created_at)
                    VALUES (1, 'WELCOME', 'Title', 'Message', TRUE, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS);
            insert.setTimestamp(1, read ? Timestamp.from(createdAt.plusSeconds(60)) : null);
            insert.setTimestamp(2, Timestamp.from(createdAt));
            return insert;
        }, key);
        return key.getKey().longValue();
    }

    private void delivery(long notificationId) {
        jdbcTemplate.update(
                "INSERT INTO email_deliveries (notification_id, to_email, next_attempt_at) VALUES (?, 'a@example.com', ?)",
                notificationId, Timestamp.from(NOW));
    }

    private List<Long> remaining() {
        return jdbcTemplate.queryForList("SELECT id FROM notifications", Long.class);
    }
}

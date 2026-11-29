package com.bank.management.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every timestamp in the database is UTC, whoever writes it (DESIGN §17).
 *
 * <p>Hibernate always wrote UTC ({@code hibernate.jdbc.time_zone}). Plain JDBC used the JVM's
 * zone (Morocco, UTC+1), so 12:00 UTC was stored as 13:00 in audit_log, outbox_events and
 * idempotency_records. Each side read its own values back correctly, which hid the problem,
 * but SQL that compares or groups raw values (reports, the outbox publisher) was off by an hour.
 * {@code connectionTimeZone=UTC} in the datasource URL fixes it; this test keeps it fixed.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DatabaseTimeZoneTest {
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void plainJdbcStoresInstantsAsUtcLikeHibernateDoes() {
        String eventId = UUID.randomUUID().toString();
        jdbcTemplate.update(
                "INSERT INTO processed_events (consumer, event_id, processed_at) VALUES ('tz-test', ?, ?)",
                eventId,
                Timestamp.from(Instant.parse("2026-01-01T12:00:00Z")));

        assertEquals("2026-01-01 12:00", jdbcTemplate.queryForObject(
                "SELECT DATE_FORMAT(processed_at, '%Y-%m-%d %H:%i') FROM processed_events WHERE event_id = ?",
                String.class,
                eventId));
    }
}

package com.bank.management.fraud.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 6.9: the outbox publisher's batch query ({@code WHERE status = 'PENDING' ... ORDER BY id}) needs
 * the index {@code (status, id)}. The first one, {@code (status, next_attempt_at, id)}, made MySQL walk
 * the whole table for every batch. The query plan itself is tested in ledger-service's OutboxPublisherTest.
 */
@SpringBootTest
@ActiveProfiles("test")
class OutboxIndexTest {
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void thePendingIndexIsStatusThenId() {
        assertThat(jdbcTemplate.queryForList(
                """
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'outbox_events' AND index_name = 'idx_outbox_pending'
                ORDER BY seq_in_index
                """,
                String.class)).containsExactly("status", "id");
    }
}

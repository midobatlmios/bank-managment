-- Task 6.9: the publisher's batch query is
--   WHERE status = 'PENDING' AND next_attempt_at <= ? ORDER BY id LIMIT n FOR UPDATE SKIP LOCKED.
-- The old index (status, next_attempt_at, id) can't give rows in id order (the range on next_attempt_at
-- sits between status and id), so MySQL walked the whole table from its first row instead: after a day
-- of load tests, 357,098 SENT rows read for every batch of 100 (4 s). With (status, id) it jumps to the
-- first PENDING row and reads them in id order. One ALTER: the table always has an index for the query.
ALTER TABLE outbox_events
    DROP INDEX idx_outbox_pending,
    ADD INDEX idx_outbox_pending (status, id);

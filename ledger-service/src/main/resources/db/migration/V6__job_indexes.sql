-- Indexes for the scheduled jobs (DESIGN §8.6, task 2.9). Without them each run would scan
-- the whole table to find the few rows it needs.

-- Cash approval expiry: "PENDING_APPROVAL and created more than 24 h ago".
CREATE INDEX idx_cash_status_time ON cash_operations (status, created_at);

-- Cleanup: "expired idempotency records".
CREATE INDEX idx_idem_expires ON idempotency_records (expires_at);

-- Cleanup: "SENT outbox rows older than 7 days".
CREATE INDEX idx_outbox_sent ON outbox_events (status, sent_at);

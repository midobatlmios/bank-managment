-- An event must reach RabbitMQ exactly as the service wrote it (DESIGN §5.4). Same reason as V5:
-- the JSON column type turns decimal numbers into floating point (100.10 came back as 100.1, and
-- 12345678901234567.89 as 1.234567890123457e16). Money is never a float (DESIGN §3, rule 6).
-- Existing rows convert as-is.
ALTER TABLE outbox_events
    MODIFY payload MEDIUMTEXT NOT NULL;

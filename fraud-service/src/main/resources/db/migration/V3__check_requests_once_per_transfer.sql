-- Task 5.3: one pre-check per transfer, and its full answer kept.
--
-- The ledger may ask twice about the same transfer: its recheck job (task 5.9) asks again when the
-- first answer never reached it, for example because it came after the ledger's 800 ms timeout. The
-- second question must get the first answer back, not a new score: otherwise one transfer could get
-- two alerts, two account freezes, and be counted twice by VELOCITY.
--
-- UNIQUE also settles two copies arriving at the same moment: only one row can be inserted; the other
-- copy rolls back and reads the winner's answer.

ALTER TABLE check_requests
    DROP INDEX idx_check_requests_transfer,
    ADD CONSTRAINT uk_check_requests_transfer UNIQUE (transfer_reference),
    -- The rules that fired, so a repeated question gets the whole answer back. JSON array of codes.
    ADD COLUMN triggered_rules JSON NOT NULL DEFAULT (JSON_ARRAY());

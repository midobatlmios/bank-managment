-- The event is stored exactly as the service wrote it (DESIGN §5.4), like V8 in ledger-service.
-- The JSON column type re-encodes what it stores: decimal numbers become floating point and keys
-- are re-sorted. Every producer has the same table, because they share the same publisher code.
-- Existing rows convert as-is.
ALTER TABLE outbox_events
    MODIFY payload MEDIUMTEXT NOT NULL;

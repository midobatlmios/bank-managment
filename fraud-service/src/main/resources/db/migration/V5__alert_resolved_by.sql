-- Task 5.5: who resolved an alert. "Who decided this was fraud?" must be on record, next to when
-- (resolved_at) and why (resolution_notes). auth's user id, like assigned_to.
ALTER TABLE fraud_alerts
    ADD COLUMN resolved_by BIGINT NULL AFTER resolved_at,
    ADD CONSTRAINT chk_fraud_alerts_resolved_by
        CHECK ((status IN ('CONFIRMED_FRAUD', 'FALSE_POSITIVE')) = (resolved_by IS NOT NULL));

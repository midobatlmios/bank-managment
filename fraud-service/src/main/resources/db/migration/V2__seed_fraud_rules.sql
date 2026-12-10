-- The 5 rules of DESIGN §9, so the pre-check works from the first start. Admins can change them
-- later through the API (task 5.6); this migration never runs again, so their changes stay.
-- Amounts are strings in the JSON so they stay exact (see V1). Hours are Casablanca time.

INSERT INTO fraud_rules (code, name, type, parameters, weight, enabled, created_at, updated_at) VALUES
('HIGH_AMOUNT', 'High amount', 'HIGH_AMOUNT',
    '{"minAmount": "20000.00"}',
    40, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('VELOCITY', 'Many transfers in a short time', 'VELOCITY',
    '{"maxChecks": 5, "windowMinutes": 10}',
    50, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('NEW_DESTINATION', 'New destination', 'NEW_DESTINATION',
    '{"minAmount": "3000.00"}',
    30, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('NIGHT_ACTIVITY', 'Night activity', 'NIGHT_ACTIVITY',
    '{"startHour": 0, "endHour": 5, "timeZone": "Africa/Casablanca", "minAmount": "2000.00"}',
    20, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6)),
('REPEATED_FAILURES', 'Repeated failures', 'REPEATED_FAILURES',
    '{"minFailures": 3, "windowMinutes": 60}',
    30, TRUE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));

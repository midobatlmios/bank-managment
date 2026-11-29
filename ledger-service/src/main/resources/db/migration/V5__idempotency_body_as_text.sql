-- A replayed request must get back exactly the first response (DESIGN §5.1).
-- The JSON column type re-encodes what it stores: decimal numbers become floating point
-- (300.00 came back as 300.0, and very large amounts could lose digits), object keys are
-- re-sorted and spaces removed. We never search inside a stored response, so plain text
-- keeps it exactly as it was sent. Existing rows convert as-is.
ALTER TABLE idempotency_records
    MODIFY response_body MEDIUMTEXT NOT NULL;

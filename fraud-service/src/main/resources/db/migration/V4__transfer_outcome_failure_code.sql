-- Task 5.4: why a transfer failed, from transfer.failed's "code" (NULL for COMPLETED and REJECTED).
--
-- The ledger also publishes transfer.failed when a customer cancels their own held transfer (code
-- CANCELLED). That is the customer's choice, not a refusal, so REPEATED_FAILURES leaves it out; it
-- needs the code to tell.
ALTER TABLE transfer_outcomes
    ADD COLUMN failure_code VARCHAR(50) NULL AFTER status;

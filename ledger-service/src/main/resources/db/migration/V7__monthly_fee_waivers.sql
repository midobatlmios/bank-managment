-- A waived monthly fee is final (DESIGN §8.6, task 2.11). Without this row, a second run of
-- the fee job later in the month would see "no FEE entry yet" and could charge the fee after
-- all, once the customer had received money. The primary key makes "one decision per account
-- per month" a database rule.
CREATE TABLE monthly_fee_waivers (
    account_id  BIGINT       NOT NULL,
    fee_month   CHAR(7)      NOT NULL,
    reason      VARCHAR(40)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (account_id, fee_month),
    CONSTRAINT fk_fee_waiver_account FOREIGN KEY (account_id)
        REFERENCES ledger_accounts(id)
);

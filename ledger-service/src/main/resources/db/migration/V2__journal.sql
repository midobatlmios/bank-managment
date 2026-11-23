CREATE TABLE journal_entries (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    reference          CHAR(36)      NOT NULL UNIQUE,
    type               VARCHAR(20)   NOT NULL,
    source             VARCHAR(20)   NOT NULL,
    source_ref         VARCHAR(100)  NOT NULL,
    currency           CHAR(3)       NOT NULL,
    description        VARCHAR(255)  NULL,
    reverses_entry_id  BIGINT        NULL UNIQUE,
    created_by         BIGINT        NULL,
    created_at         DATETIME(6)   NOT NULL,
    UNIQUE KEY uk_source (source, source_ref),
    CONSTRAINT fk_reverses FOREIGN KEY (reverses_entry_id)
        REFERENCES journal_entries(id)
);

CREATE TABLE postings (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    entry_id       BIGINT        NOT NULL,
    account_id     BIGINT        NOT NULL,
    direction      VARCHAR(6)    NOT NULL,
    amount         DECIMAL(19,2) NOT NULL,
    balance_after  DECIMAL(19,2) NULL,
    created_at     DATETIME(6)   NOT NULL,
    CONSTRAINT chk_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT fk_post_entry FOREIGN KEY (entry_id)
        REFERENCES journal_entries(id),
    CONSTRAINT fk_post_account FOREIGN KEY (account_id)
        REFERENCES ledger_accounts(id),
    INDEX idx_account_time (account_id, created_at)
);

CREATE TABLE transfers (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    reference         CHAR(36)      NOT NULL UNIQUE,
    user_id           BIGINT        NOT NULL,
    from_account_id   BIGINT        NOT NULL,
    to_account_id     BIGINT        NOT NULL,
    amount            DECIMAL(19,2) NOT NULL,
    currency          CHAR(3)       NOT NULL,
    description       VARCHAR(140)  NULL,
    status            VARCHAR(12)   NOT NULL,
    hold_reason       VARCHAR(20)   NULL,
    hold_expires_at   DATETIME(6)   NULL,
    fraud_decision    VARCHAR(10)   NULL,
    fraud_score       INT           NULL,
    failure_code      VARCHAR(40)   NULL,
    journal_entry_id  BIGINT        NULL,
    completed_at      DATETIME(6)   NULL,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        DATETIME(6)   NOT NULL,
    updated_at        DATETIME(6)   NOT NULL,
    INDEX idx_from_time (from_account_id, created_at),
    INDEX idx_status_hold (status, hold_expires_at),
    INDEX idx_user_time (user_id, created_at),
    CONSTRAINT chk_transfer_amount_positive CHECK (amount > 0),
    CONSTRAINT fk_transfer_from_account FOREIGN KEY (from_account_id)
        REFERENCES ledger_accounts(id),
    CONSTRAINT fk_transfer_to_account FOREIGN KEY (to_account_id)
        REFERENCES ledger_accounts(id),
    CONSTRAINT fk_transfer_journal_entry FOREIGN KEY (journal_entry_id)
        REFERENCES journal_entries(id)
);

CREATE TABLE cash_operations (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    reference         CHAR(36)      NOT NULL UNIQUE,
    type              VARCHAR(10)   NOT NULL,
    account_id        BIGINT        NOT NULL,
    amount            DECIMAL(19,2) NOT NULL,
    currency          CHAR(3)       NOT NULL,
    status            VARCHAR(20)   NOT NULL,
    requested_by      BIGINT        NOT NULL,
    approved_by       BIGINT        NULL,
    failure_code      VARCHAR(40)   NULL,
    journal_entry_id  BIGINT        NULL,
    created_at        DATETIME(6)   NOT NULL,
    updated_at        DATETIME(6)   NOT NULL,
    CONSTRAINT chk_cash_amount_positive CHECK (amount > 0),
    CONSTRAINT fk_cash_account FOREIGN KEY (account_id)
        REFERENCES ledger_accounts(id),
    CONSTRAINT fk_cash_journal_entry FOREIGN KEY (journal_entry_id)
        REFERENCES journal_entries(id)
);

CREATE TABLE account_freezes (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id    BIGINT       NOT NULL,
    type          VARCHAR(20)  NOT NULL,
    reason        VARCHAR(500) NOT NULL,
    external_ref  VARCHAR(64)  NULL,
    created_by    BIGINT       NULL,
    created_at    DATETIME(6)  NOT NULL,
    released_at   DATETIME(6)  NULL,
    released_by   BIGINT       NULL,
    release_note  VARCHAR(500) NULL,
    UNIQUE KEY uk_freeze_ext (type, external_ref),
    INDEX idx_freeze_account (account_id, released_at),
    CONSTRAINT fk_freeze_account FOREIGN KEY (account_id)
        REFERENCES ledger_accounts(id)
);

CREATE TABLE daily_balances (
    account_id       BIGINT        NOT NULL,
    balance_date     DATE          NOT NULL,
    closing_balance  DECIMAL(19,2) NOT NULL,
    PRIMARY KEY (account_id, balance_date),
    CONSTRAINT fk_daily_balance_account FOREIGN KEY (account_id)
        REFERENCES ledger_accounts(id)
);

CREATE TABLE idempotency_records (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    scope            VARCHAR(60) NOT NULL,
    idem_key         VARCHAR(64) NOT NULL,
    request_hash     CHAR(64)    NOT NULL,
    response_status  INT         NOT NULL,
    response_body    JSON        NOT NULL,
    created_at       DATETIME(6) NOT NULL,
    expires_at       DATETIME(6) NOT NULL,
    UNIQUE KEY uk_scope_key (scope, idem_key)
);

CREATE TABLE reconciliation_runs (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    started_at   DATETIME(6) NOT NULL,
    finished_at  DATETIME(6) NULL,
    status       VARCHAR(10) NOT NULL,
    details      JSON        NULL
);

CREATE TABLE outbox_events (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id          CHAR(36)      NOT NULL UNIQUE,
    aggregate_type    VARCHAR(100)  NOT NULL,
    aggregate_id      VARCHAR(100)  NOT NULL,
    aggregate_version BIGINT        NOT NULL,
    event_type        VARCHAR(100)  NOT NULL,
    routing_key       VARCHAR(200)  NOT NULL,
    payload           JSON          NOT NULL,
    status            VARCHAR(10)   NOT NULL,
    attempts          INT           NOT NULL DEFAULT 0,
    next_attempt_at   DATETIME(6)   NOT NULL,
    created_at        DATETIME(6)   NOT NULL,
    sent_at           DATETIME(6)   NULL,
    INDEX idx_outbox_pending (status, next_attempt_at, id),
    CONSTRAINT chk_outbox_status
        CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT chk_outbox_attempts CHECK (attempts >= 0)
);

CREATE TABLE processed_events (
    consumer       VARCHAR(100) NOT NULL,
    event_id       CHAR(36)     NOT NULL,
    processed_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (consumer, event_id)
);

CREATE TABLE audit_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    actor_id    BIGINT       NULL,
    actor_role  VARCHAR(30)  NULL,
    action      VARCHAR(100) NOT NULL,
    target_type VARCHAR(100) NOT NULL,
    target_id   VARCHAR(100) NOT NULL,
    details     JSON         NULL,
    ip          VARCHAR(45)  NULL,
    created_at  DATETIME(6)  NOT NULL,
    INDEX idx_audit_actor_time (actor_id, created_at),
    INDEX idx_audit_target (target_type, target_id)
);

CREATE TABLE shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until DATETIME(3)  NOT NULL,
    locked_at  DATETIME(3)  NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);

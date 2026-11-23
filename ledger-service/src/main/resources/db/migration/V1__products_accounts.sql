CREATE TABLE account_products (
    id                            BIGINT AUTO_INCREMENT PRIMARY KEY,
    code                          VARCHAR(30)  NOT NULL UNIQUE,
    name                          VARCHAR(100) NOT NULL,
    monthly_fee                   DECIMAL(19,2) NOT NULL DEFAULT 0,
    annual_interest_rate          DECIMAL(5,2)  NOT NULL DEFAULT 0,
    default_overdraft_limit       DECIMAL(19,2) NOT NULL DEFAULT 0,
    default_daily_transfer_limit  DECIMAL(19,2) NOT NULL,
    default_per_transfer_limit    DECIMAL(19,2) NOT NULL,
    max_accounts_per_user         INT NOT NULL DEFAULT 1,
    active                        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at                    DATETIME(6) NOT NULL,
    updated_at                    DATETIME(6) NOT NULL,
    CONSTRAINT chk_limits CHECK (
        default_per_transfer_limit <= default_daily_transfer_limit
    )
);

CREATE TABLE ledger_accounts (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_number        CHAR(24)      NULL UNIQUE,
    system_code           VARCHAR(40)   NULL UNIQUE,
    kind                  VARCHAR(10)   NOT NULL,
    type                  VARCHAR(10)   NOT NULL,
    owner_user_id         BIGINT        NULL,
    owner_display_name    VARCHAR(60)   NULL,
    product_id            BIGINT        NULL,
    currency              CHAR(3)       NOT NULL,
    balance               DECIMAL(19,2) NOT NULL DEFAULT 0,
    overdraft_limit       DECIMAL(19,2) NOT NULL DEFAULT 0,
    daily_transfer_limit  DECIMAL(19,2) NULL,
    per_transfer_limit    DECIMAL(19,2) NULL,
    status                VARCHAR(10)   NOT NULL,
    opened_at             DATETIME(6)   NOT NULL,
    closed_at             DATETIME(6)   NULL,
    version               BIGINT        NOT NULL DEFAULT 0,
    created_at            DATETIME(6)   NOT NULL,
    updated_at            DATETIME(6)   NOT NULL,
    INDEX idx_owner (owner_user_id),
    CONSTRAINT fk_acc_product FOREIGN KEY (product_id)
        REFERENCES account_products(id)
);

CREATE TABLE account_number_seq (
    id          TINYINT UNSIGNED NOT NULL PRIMARY KEY,
    next_value  BIGINT UNSIGNED NOT NULL,
    CONSTRAINT chk_account_number_sequence
        CHECK (next_value <= 9999999999999999)
);

INSERT INTO account_number_seq (id, next_value)
VALUES (1, 1);

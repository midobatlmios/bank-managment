-- fraud-service schema (DESIGN §9). Every DATETIME holds UTC (§17). Money is DECIMAL(19,2), like the
-- ledger. Account, user and transfer ids are the ledger's and auth's, so no foreign keys to them:
-- they live in other schemas (database per service, §3).

-- The rules the pre-check runs. Seeded by V2; admins change them through the API (task 5.6).
CREATE TABLE fraud_rules (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    code        VARCHAR(50)  NOT NULL,
    name        VARCHAR(100) NOT NULL,
    -- Which Java class evaluates the rule (task 5.2). Two rules may share a type with different
    -- parameters, for example a second amount threshold.
    type        VARCHAR(30)  NOT NULL,
    -- JSON: MySQL refuses text that isn't valid JSON. Amounts are written as strings ("20000.00"):
    -- the JSON type stores numbers as floating point, and a threshold must stay exact.
    parameters  JSON         NOT NULL,
    weight      INT          NOT NULL,
    enabled     BOOLEAN      NOT NULL DEFAULT TRUE,
    -- Optimistic locking: two admins editing the same rule can't overwrite each other.
    version     BIGINT       NOT NULL DEFAULT 0,
    created_at  DATETIME(6)  NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    CONSTRAINT uk_fraud_rules_code UNIQUE (code),
    CONSTRAINT chk_fraud_rules_type
        CHECK (type IN ('HIGH_AMOUNT', 'VELOCITY', 'NEW_DESTINATION', 'NIGHT_ACTIVITY', 'REPEATED_FAILURES')),
    CONSTRAINT chk_fraud_rules_weight CHECK (weight BETWEEN 1 AND 100)
);

-- Every pre-check received, written in the same transaction as the answer. The VELOCITY rule counts
-- these rows, so it never misses a check that is still running elsewhere.
CREATE TABLE check_requests (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    transfer_reference CHAR(36)      NOT NULL,
    user_id            BIGINT        NOT NULL,
    from_account_id    BIGINT        NOT NULL,
    to_account_id      BIGINT        NOT NULL,
    amount             DECIMAL(19,2) NOT NULL,
    decision           VARCHAR(10)   NOT NULL,
    score              INT           NOT NULL,
    created_at         DATETIME(6)   NOT NULL,
    CONSTRAINT chk_check_requests_amount CHECK (amount > 0),
    CONSTRAINT chk_check_requests_decision CHECK (decision IN ('ALLOW', 'REVIEW', 'BLOCK')),
    CONSTRAINT chk_check_requests_score CHECK (score BETWEEN 0 AND 100),
    -- VELOCITY: "checks from this account in the last 10 minutes".
    INDEX idx_check_requests_account_time (from_account_id, created_at),
    INDEX idx_check_requests_transfer (transfer_reference)
);

-- How each transfer ended, copied from the ledger's transfer.* events (task 5.4).
CREATE TABLE transfer_outcomes (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    transfer_reference CHAR(36)      NOT NULL,
    from_account_id    BIGINT        NOT NULL,
    to_account_id      BIGINT        NOT NULL,
    amount             DECIMAL(19,2) NOT NULL,
    status             VARCHAR(10)   NOT NULL,
    occurred_at        DATETIME(6)   NOT NULL,
    -- A transfer ends only once: COMPLETED, FAILED and REJECTED are all final.
    CONSTRAINT uk_transfer_outcomes_reference UNIQUE (transfer_reference),
    CONSTRAINT chk_transfer_outcomes_status CHECK (status IN ('COMPLETED', 'FAILED', 'REJECTED')),
    -- NEW_DESTINATION: "has this account ever completed a transfer to that one?"
    INDEX idx_transfer_outcomes_pair (from_account_id, to_account_id, status),
    -- REPEATED_FAILURES: "failures from this account in the last hour".
    INDEX idx_transfer_outcomes_account_time (from_account_id, occurred_at)
);

-- One alert per risky transfer (REVIEW or BLOCK), and what staff and the customer said about it.
CREATE TABLE fraud_alerts (
    id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
    -- Shown to people and sent in events, instead of the numeric id.
    reference          CHAR(36)      NOT NULL,
    user_id            BIGINT        NOT NULL,
    account_id         BIGINT        NOT NULL,
    transfer_reference CHAR(36)      NOT NULL,
    -- JSON array of rule codes, for example ["HIGH_AMOUNT", "NIGHT_ACTIVITY"].
    triggered_rules    JSON          NOT NULL,
    risk_score         INT           NOT NULL,
    severity           VARCHAR(10)   NOT NULL,
    decision           VARCHAR(10)   NOT NULL,
    status             VARCHAR(20)   NOT NULL DEFAULT 'OPEN',
    customer_response  VARCHAR(25)   NULL,
    assigned_to        BIGINT        NULL,
    resolution_notes   VARCHAR(1000) NULL,
    resolved_at        DATETIME(6)   NULL,
    -- Optimistic locking: an employee resolving and the customer answering at the same moment.
    version            BIGINT        NOT NULL DEFAULT 0,
    created_at         DATETIME(6)   NOT NULL,
    updated_at         DATETIME(6)   NOT NULL,
    CONSTRAINT uk_fraud_alerts_reference UNIQUE (reference),
    CONSTRAINT chk_fraud_alerts_score CHECK (risk_score BETWEEN 0 AND 100),
    CONSTRAINT chk_fraud_alerts_severity CHECK (severity IN ('MEDIUM', 'HIGH', 'CRITICAL')),
    -- ALLOW never creates an alert (§9).
    CONSTRAINT chk_fraud_alerts_decision CHECK (decision IN ('REVIEW', 'BLOCK')),
    CONSTRAINT chk_fraud_alerts_status
        CHECK (status IN ('OPEN', 'INVESTIGATING', 'CONFIRMED_FRAUD', 'FALSE_POSITIVE')),
    CONSTRAINT chk_fraud_alerts_customer_response
        CHECK (customer_response IN ('CONFIRMED_BY_CUSTOMER', 'DENIED_BY_CUSTOMER')),
    -- A resolved alert always says when.
    CONSTRAINT chk_fraud_alerts_resolved
        CHECK ((status IN ('CONFIRMED_FRAUD', 'FALSE_POSITIVE')) = (resolved_at IS NOT NULL)),
    -- Staff list: "open alerts, most severe first".
    INDEX idx_fraud_alerts_status (status, severity, created_at),
    -- Customer list: "my alerts".
    INDEX idx_fraud_alerts_user (user_id, created_at),
    INDEX idx_fraud_alerts_transfer (transfer_reference)
);

-- Transactional outbox (§5.4) for fraud.alert.*. Same columns as in the other services: the same
-- common-web code writes and publishes them. payload is text, not JSON, so amounts stay exact.
CREATE TABLE outbox_events (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id          CHAR(36)      NOT NULL UNIQUE,
    aggregate_type    VARCHAR(100)  NOT NULL,
    aggregate_id      VARCHAR(100)  NOT NULL,
    aggregate_version BIGINT        NOT NULL,
    event_type        VARCHAR(100)  NOT NULL,
    routing_key       VARCHAR(200)  NOT NULL,
    payload           MEDIUMTEXT    NOT NULL,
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

-- Events already handled (§5.5). Same columns as in the other services: the same shared code uses them.
CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     CHAR(36)     NOT NULL,
    processed_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (consumer, event_id)
);

-- auth-service schema, part 2: the shared infrastructure tables.
-- They must match ledger-service's copies column for column, because the same common-web code
-- (AuditService, OutboxService) writes into them. Each service still has its own copy in its own
-- schema: database per service (DESIGN §3, rule 2).

-- Transactional outbox (§5.4): user.registered, user.kyc-changed, ... are written here in the
-- same transaction as the user change, then published to RabbitMQ by a later job.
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

-- Audit log (§5.7): KYC decisions, role changes, locks, staff creation.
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

-- ShedLock (§5.6): one row per job name, "locked until" in the database's clock.
CREATE TABLE shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until DATETIME(3)  NOT NULL,
    locked_at  DATETIME(3)  NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);

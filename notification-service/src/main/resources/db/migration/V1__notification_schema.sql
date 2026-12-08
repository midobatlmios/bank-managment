-- notification-service schema (DESIGN §10). Every DATETIME holds UTC (§17).

-- Our own copy of what we need to know about each user, fed by user.* events. With it we can send
-- an email or greet someone by name without calling auth-service.
CREATE TABLE user_directory (
    -- auth-service's id, not one of ours: no AUTO_INCREMENT.
    user_id           BIGINT       NOT NULL PRIMARY KEY,
    email             VARCHAR(150) NOT NULL,
    first_name        VARCHAR(50)  NOT NULL,
    language          VARCHAR(2)   NOT NULL,
    role              VARCHAR(20)  NOT NULL,
    status            VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    -- The version of the user in auth-service. An event with an older version is ignored (§5.5).
    aggregate_version BIGINT       NOT NULL,
    CONSTRAINT chk_user_directory_language CHECK (language IN ('FR', 'EN')),
    CONSTRAINT chk_user_directory_role CHECK (role IN ('CUSTOMER', 'EMPLOYEE', 'ADMIN')),
    CONSTRAINT chk_user_directory_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED')),
    -- Staff notifications and a broadcast to one role.
    INDEX idx_user_directory_role (role, status)
);

-- user_id has no foreign key to user_directory, here and below: events from two services can arrive
-- in any order, so a notification may come before we know its user.
CREATE TABLE notifications (
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id    BIGINT        NOT NULL,
    type       VARCHAR(50)   NOT NULL,
    title      VARCHAR(200)  NOT NULL,
    message    VARCHAR(1000) NOT NULL,
    -- Where a click leads in the frontend, for example /transfers/TRF-...
    link       VARCHAR(255)  NULL,
    -- NULL = unread.
    read_at    DATETIME(6)   NULL,
    created_at DATETIME(6)   NOT NULL,
    -- "My notifications", newest first.
    INDEX idx_notifications_user (user_id, created_at, id),
    -- The unread count and the "unread only" list.
    INDEX idx_notifications_unread (user_id, read_at),
    -- The nightly cleanup after 90 days.
    INDEX idx_notifications_created (created_at)
);

-- One email per notification, and what happened to it.
CREATE TABLE email_deliveries (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    notification_id BIGINT       NOT NULL,
    to_email        VARCHAR(150) NOT NULL,
    status          VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    attempts        INT          NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6)  NOT NULL,
    last_error      VARCHAR(500) NULL,
    -- UNIQUE: the same notification can't be emailed twice, even if our code has a bug.
    CONSTRAINT uk_email_deliveries_notification UNIQUE (notification_id),
    -- CASCADE: the cleanup deletes old notifications, and their deliveries go with them.
    CONSTRAINT fk_email_deliveries_notification
        FOREIGN KEY (notification_id) REFERENCES notifications (id) ON DELETE CASCADE,
    CONSTRAINT chk_email_deliveries_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT chk_email_deliveries_attempts CHECK (attempts >= 0),
    -- What the email job looks for.
    INDEX idx_email_deliveries_pending (status, next_attempt_at, id)
);

-- Only what a user changed: no row means both channels are on.
CREATE TABLE notification_preferences (
    id      BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT      NOT NULL,
    type    VARCHAR(50) NOT NULL,
    in_app  BOOLEAN     NOT NULL DEFAULT TRUE,
    email   BOOLEAN     NOT NULL DEFAULT TRUE,
    CONSTRAINT uk_notification_preferences UNIQUE (user_id, type),
    -- Nobody can be left without any warning about their own security (§10).
    CONSTRAINT chk_notification_preferences_security
        CHECK (in_app OR email OR type NOT IN ('PASSWORD_CHANGED', 'FRAUD_ALERT', 'ACCOUNT_FROZEN'))
);

-- Events already handled (§5.5). Same columns as in ledger-service: the same shared code uses both.
CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     CHAR(36)     NOT NULL,
    processed_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (consumer, event_id)
);

-- ShedLock (§5.6), for the email and cleanup jobs.
CREATE TABLE shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until DATETIME(3)  NOT NULL,
    locked_at  DATETIME(3)  NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);

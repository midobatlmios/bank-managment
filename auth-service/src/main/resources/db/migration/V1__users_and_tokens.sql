-- auth-service schema, part 1: users and their tokens (DESIGN §7).
-- Every DATETIME holds UTC (§17).

CREATE TABLE users (
    id                    BIGINT AUTO_INCREMENT PRIMARY KEY,
    first_name            VARCHAR(50)   NOT NULL,
    last_name             VARCHAR(50)   NOT NULL,
    email                 VARCHAR(150)  NOT NULL,
    password_hash         VARCHAR(100)  NOT NULL,
    -- phone, national ID and date of birth are required at signup (§7 Validation), but a staff
    -- account created by an admin (POST /api/staff) may not have them. NULL is allowed, and a
    -- UNIQUE index in MySQL accepts many NULLs, so uniqueness still holds for real values.
    phone                 VARCHAR(16)   NULL,
    -- National ID (§6.4): AES-GCM ciphertext (IV + data + tag) to read it back, plus an HMAC
    -- to check uniqueness. AES-GCM uses a random IV, so the same ID never encrypts twice to
    -- the same bytes: a UNIQUE index on the ciphertext would never find a duplicate.
    -- The HMAC is deterministic (same ID + same key = same 32 bytes), so it can be UNIQUE.
    national_id_enc       VARBINARY(255) NULL,
    national_id_hmac      BINARY(32)    NULL,
    date_of_birth         DATE          NULL,
    language              VARCHAR(2)    NOT NULL DEFAULT 'FR',
    role                  VARCHAR(20)   NOT NULL,
    status                VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    kyc_status            VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    kyc_note              VARCHAR(500)  NULL,
    kyc_reviewed_by       BIGINT        NULL,
    kyc_reviewed_at       DATETIME(6)   NULL,
    failed_login_attempts INT           NOT NULL DEFAULT 0,
    locked_until          DATETIME(6)   NULL,
    last_login_at         DATETIME(6)   NULL,
    -- true for staff and the seeded admin: their first password is temporary (§6.1, §7).
    must_change_password  BOOLEAN       NOT NULL DEFAULT FALSE,
    version               BIGINT        NOT NULL DEFAULT 0,
    created_at            DATETIME(6)   NOT NULL,
    updated_at            DATETIME(6)   NOT NULL,
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT uk_users_phone UNIQUE (phone),
    CONSTRAINT uk_users_national_id_hmac UNIQUE (national_id_hmac),
    CONSTRAINT fk_users_kyc_reviewed_by FOREIGN KEY (kyc_reviewed_by) REFERENCES users (id),
    CONSTRAINT chk_users_language CHECK (language IN ('FR', 'EN')),
    CONSTRAINT chk_users_role CHECK (role IN ('CUSTOMER', 'EMPLOYEE', 'ADMIN')),
    CONSTRAINT chk_users_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED')),
    CONSTRAINT chk_users_kyc_status CHECK (kyc_status IN ('PENDING', 'VERIFIED', 'REJECTED')),
    CONSTRAINT chk_users_failed_logins CHECK (failed_login_attempts >= 0),
    -- Both halves of a national ID go together: never a ciphertext without its HMAC.
    CONSTRAINT chk_users_national_id_pair
        CHECK ((national_id_enc IS NULL) = (national_id_hmac IS NULL)),
    -- Staff search and the KYC queue filter on these.
    INDEX idx_users_role_status (role, status),
    INDEX idx_users_kyc_status (kyc_status, created_at)
);

-- Refresh tokens (§6.1). Only the SHA-256 hash is stored: a database leak does not give
-- anyone a usable token. family_id groups one login's chain of rotated tokens, so reuse of
-- an old token can revoke the whole chain.
CREATE TABLE refresh_tokens (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id        BIGINT       NOT NULL,
    family_id      CHAR(36)     NOT NULL,
    token_hash     BINARY(32)   NOT NULL,
    expires_at     DATETIME(6)  NOT NULL,
    revoked_at     DATETIME(6)  NULL,
    replaced_by_id BIGINT       NULL,
    created_at     DATETIME(6)  NOT NULL,
    CONSTRAINT uk_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_refresh_tokens_replaced_by FOREIGN KEY (replaced_by_id) REFERENCES refresh_tokens (id),
    INDEX idx_refresh_tokens_family (family_id),
    INDEX idx_refresh_tokens_user (user_id, revoked_at),
    INDEX idx_refresh_tokens_expires (expires_at)
);

-- Password reset links (§6.4, §7): single use (used_at), valid 30 minutes, hash only.
CREATE TABLE password_reset_tokens (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    token_hash  BINARY(32)   NOT NULL,
    expires_at  DATETIME(6)  NOT NULL,
    used_at     DATETIME(6)  NULL,
    created_at  DATETIME(6)  NOT NULL,
    CONSTRAINT uk_password_reset_tokens_hash UNIQUE (token_hash),
    CONSTRAINT fk_password_reset_tokens_user FOREIGN KEY (user_id) REFERENCES users (id),
    INDEX idx_password_reset_tokens_user (user_id),
    INDEX idx_password_reset_tokens_expires (expires_at)
);

package com.bank.management.auth.password;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A password reset link (DESIGN §7, table {@code password_reset_tokens}): valid 30 minutes, usable
 * once. Like refresh tokens, only the SHA-256 of the token is stored; the raw token exists only
 * in the email.
 */
@Entity
@Table(name = "password_reset_tokens")
public class PasswordResetToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "token_hash", nullable = false, length = 32)
    private byte[] tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PasswordResetToken() {
        // for JPA
    }

    public PasswordResetToken(long userId, byte[] tokenHash, Instant expiresAt, Instant createdAt) {
        this.userId = userId;
        this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash").clone();
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /** Usable = never used and not expired. */
    public boolean isUsable(Instant now) {
        return usedAt == null && now.isBefore(expiresAt);
    }

    public void markUsed(Instant now) {
        usedAt = Objects.requireNonNull(now, "now");
    }

    public long getUserId() {
        return userId;
    }

    public Instant getUsedAt() {
        return usedAt;
    }
}

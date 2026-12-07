package com.bank.management.auth.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** The lockout rules on the User itself: plain Java, no Spring, no database. */
class UserLockoutTest {
    private static final Instant NOW = Instant.parse("2026-06-15T10:00:00Z");
    private static final Duration LOCKOUT = Duration.ofMinutes(15);

    private static User user() {
        return User.newCustomer("Amina", "Benali", "a@example.com", "hash", "+212600000001",
                new byte[] {1}, new byte[32], LocalDate.of(1995, 4, 12), Language.FR, NOW);
    }

    @Test
    void fifthFailureLocksAndResetsTheCount() {
        User user = user();
        for (int i = 1; i <= 4; i++) {
            assertThat(user.recordFailedLogin(NOW, 5, LOCKOUT)).isFalse();
        }
        assertThat(user.getFailedLoginAttempts()).isEqualTo(4);

        assertThat(user.recordFailedLogin(NOW, 5, LOCKOUT)).isTrue();

        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isEqualTo(NOW.plus(LOCKOUT));
    }

    @Test
    void lockEndsExactlyAfterTheLockout() {
        User user = user();
        for (int i = 1; i <= 5; i++) {
            user.recordFailedLogin(NOW, 5, LOCKOUT);
        }

        assertThat(user.isTemporarilyLocked(NOW)).isTrue();
        assertThat(user.isTemporarilyLocked(NOW.plus(LOCKOUT).minusNanos(1))).isTrue();
        assertThat(user.isTemporarilyLocked(NOW.plus(LOCKOUT))).isFalse();
    }

    @Test
    void successClearsEverything() {
        User user = user();
        user.recordFailedLogin(NOW, 5, LOCKOUT);

        user.recordSuccessfulLogin(NOW);

        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isNull();
        assertThat(user.getLastLoginAt()).isEqualTo(NOW);
        assertThat(user.isTemporarilyLocked(NOW)).isFalse();
    }
}

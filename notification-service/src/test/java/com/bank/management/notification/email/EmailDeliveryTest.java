package com.bank.management.notification.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Task 4.11: the life of one email, without Spring or a database. */
class EmailDeliveryTest {
    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    @Test
    void aNewEmailIsDueAtOnce() {
        EmailDelivery delivery = new EmailDelivery(7, "sara@example.com", NOW);

        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.PENDING);
        assertThat(delivery.getAttempts()).isZero();
        assertThat(delivery.getNextAttemptAt()).isEqualTo(NOW);
    }

    @Test
    void sentCountsTheTry() {
        EmailDelivery delivery = new EmailDelivery(7, "sara@example.com", NOW);
        delivery.markFailedAttempt("timeout", NOW);

        delivery.markSent();

        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.SENT);
        assertThat(delivery.getAttempts()).isEqualTo(2);
        assertThat(delivery.getLastError()).isNull();
    }

    @Test
    void waitsLongerAfterEachFailureThenGivesUpAfterThreeTries() {
        EmailDelivery delivery = new EmailDelivery(7, "sara@example.com", NOW);

        delivery.markFailedAttempt("timeout", NOW);
        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(NOW.plus(Duration.ofMinutes(1)));

        Instant second = NOW.plus(Duration.ofMinutes(1));
        delivery.markFailedAttempt("timeout", second);
        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.PENDING);
        assertThat(delivery.getNextAttemptAt()).isEqualTo(second.plus(Duration.ofMinutes(4)));

        delivery.markFailedAttempt("connection refused", second.plus(Duration.ofMinutes(4)));
        assertThat(delivery.getStatus()).isEqualTo(EmailDeliveryStatus.FAILED);
        assertThat(delivery.getAttempts()).isEqualTo(EmailDelivery.MAX_ATTEMPTS);
        assertThat(delivery.getLastError()).isEqualTo("connection refused");
    }

    @Test
    void aLongOrMissingErrorStillFitsTheColumn() {
        EmailDelivery delivery = new EmailDelivery(7, "sara@example.com", NOW);

        delivery.markFailedAttempt("x".repeat(2_000), NOW);
        assertThat(delivery.getLastError()).hasSize(EmailDelivery.LAST_ERROR_MAX).endsWith("…");

        delivery.markFailedAttempt(null, NOW);
        assertThat(delivery.getLastError()).isEqualTo("unknown error");
    }
}

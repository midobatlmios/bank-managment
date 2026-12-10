package com.bank.management.notification.email;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;

/**
 * One email to send for one notification (DESIGN §10, task 4.11).
 *
 * <p>The row is written in the <b>same transaction</b> as the notification, while the event is
 * handled. The email itself is sent later by {@link EmailDeliveryJob}. Why not send it right away,
 * inside the event handler? Because a slow or broken mail server would then slow down or fail the
 * event, and RabbitMQ would retry the whole event (and could put it in the .dlq). Here the event
 * finishes at once, and the mail server's problems only delay the email.
 *
 * <p>Subject and text are not stored here: they are the notification's title and message, already
 * written in the user's language.
 */
@Entity
@Table(name = "email_deliveries")
public class EmailDelivery {
    /** Tries in all, the first one included. After the last failure the email is FAILED. */
    public static final int MAX_ATTEMPTS = 3;
    static final int LAST_ERROR_MAX = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notification_id", nullable = false)
    private long notificationId;

    @Column(name = "to_email", nullable = false, length = 150)
    private String toEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private EmailDeliveryStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = LAST_ERROR_MAX)
    private String lastError;

    protected EmailDelivery() {
    }

    /** A new email, to send as soon as the job runs. */
    public EmailDelivery(long notificationId, String toEmail, Instant now) {
        this.notificationId = notificationId;
        this.toEmail = toEmail;
        this.status = EmailDeliveryStatus.PENDING;
        this.attempts = 0;
        this.nextAttemptAt = now;
    }

    public void markSent() {
        attempts++;
        status = EmailDeliveryStatus.SENT;
        lastError = null;
    }

    /** One more failed try: wait longer before the next one, or give up after the last one. */
    /**
     * The mail server couldn't take it (down, busy, over its limit): not this email's fault, so it
     * keeps its tries and stays due (DESIGN §10). Only the reason is kept, for whoever looks.
     */
    public void noteServerProblem(String error) {
        lastError = shorten(error == null ? "mail server unavailable" : error);
    }

    public void markFailedAttempt(String error, Instant now) {
        attempts++;
        lastError = shorten(error == null ? "unknown error" : error);
        if (attempts >= MAX_ATTEMPTS) {
            status = EmailDeliveryStatus.FAILED;
        } else {
            nextAttemptAt = now.plus(backoff(attempts));
        }
    }

    /**
     * Waits 1 minute after the first failure, 4 minutes after the second. Growing waits give a
     * mail server that is down for a while a chance to come back, without hammering it.
     */
    static Duration backoff(int attemptsSoFar) {
        return Duration.ofMinutes(1L << (2 * (attemptsSoFar - 1)));
    }

    private static String shorten(String text) {
        return text.length() <= LAST_ERROR_MAX ? text : text.substring(0, LAST_ERROR_MAX - 1) + "…";
    }

    public Long getId() {
        return id;
    }

    public long getNotificationId() {
        return notificationId;
    }

    public String getToEmail() {
        return toEmail;
    }

    public EmailDeliveryStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastError() {
        return lastError;
    }
}

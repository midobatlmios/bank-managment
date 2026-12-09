package com.bank.management.notification.inbox;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One message in a user's in-app inbox (DESIGN §10). Title and message are stored already written,
 * in the user's language: changing a template later does not rewrite old notifications.
 */
@Entity
@Table(name = "notifications")
public class Notification {
    public static final int TITLE_MAX = 200;
    public static final int MESSAGE_MAX = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private NotificationType type;

    @Column(nullable = false, length = TITLE_MAX)
    private String title;

    @Column(nullable = false, length = MESSAGE_MAX)
    private String message;

    private String link;

    /** Shown in the inbox. False when the user wants this type by email only (DESIGN §10). */
    @Column(name = "in_app", nullable = false)
    private boolean inApp;

    @Column(name = "read_at")
    private Instant readAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Notification() {
    }

    public Notification(
            long userId, NotificationType type, RenderedText text, String link, boolean inApp, Instant createdAt) {
        this.userId = userId;
        this.inApp = inApp;
        this.type = type;
        this.title = shorten(text.title(), TITLE_MAX);
        this.message = shorten(text.message(), MESSAGE_MAX);
        this.link = link;
        this.createdAt = createdAt;
    }

    /**
     * Too long for the column → cut, with "…". A KYC note written by an employee can be long, and a
     * notification cut short is better than an event that fails 4 times and ends in the .dlq.
     */
    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    /** Only the first read counts: reading again keeps the original time, so a retry is harmless. */
    public void markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
        }
    }

    public Long getId() {
        return id;
    }

    public long getUserId() {
        return userId;
    }

    public NotificationType getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public String getMessage() {
        return message;
    }

    public String getLink() {
        return link;
    }

    public boolean isInApp() {
        return inApp;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

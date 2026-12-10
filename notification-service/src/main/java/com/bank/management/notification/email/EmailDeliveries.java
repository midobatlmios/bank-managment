package com.bank.management.notification.email;

import com.bank.management.notification.inbox.Notification;
import com.bank.management.notification.inbox.NotificationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database side of the email job: each method is its own short transaction.
 *
 * <p>The email itself is sent <b>between</b> two transactions, never inside one: a mail server can
 * take seconds to answer, and a transaction held open that long keeps its database connection
 * and its locks for nothing.
 */
@Service
public class EmailDeliveries {
    private final EmailDeliveryRepository deliveries;
    private final NotificationRepository notifications;
    private final Clock clock;
    private final String frontendUrl;

    public EmailDeliveries(
            EmailDeliveryRepository deliveries,
            NotificationRepository notifications,
            Clock clock,
            @Value("${banking.mail.frontend-url}") String frontendUrl) {
        this.deliveries = deliveries;
        this.notifications = notifications;
        this.clock = clock;
        this.frontendUrl = frontendUrl.endsWith("/") ? frontendUrl.substring(0, frontendUrl.length() - 1) : frontendUrl;
    }

    /** Called while the event is handled, in its transaction: the email waits for the job. */
    @Transactional
    public EmailDelivery schedule(Notification notification, String toEmail) {
        return deliveries.save(new EmailDelivery(notification.getId(), toEmail, Instant.now(clock)));
    }

    /**
     * The email to send for this delivery, or empty if there is nothing to do any more: another run
     * already sent it or gave up, or the notification is gone (the 90-day cleanup).
     */
    @Transactional(readOnly = true)
    public Optional<EmailMessage> prepare(long deliveryId) {
        return deliveries.findById(deliveryId)
                .filter(delivery -> delivery.getStatus() == EmailDeliveryStatus.PENDING)
                .flatMap(delivery -> notifications.findById(delivery.getNotificationId())
                        .map(notification -> new EmailMessage(
                                delivery.getToEmail(), notification.getTitle(), text(notification))));
    }

    @Transactional
    public void markSent(long deliveryId) {
        deliveries.findById(deliveryId).ifPresent(EmailDelivery::markSent);
    }

    /** The server couldn't take it: no try counted (see {@link EmailDelivery#noteServerProblem}). */
    @Transactional
    public void noteServerProblem(long deliveryId, String error) {
        deliveries.findById(deliveryId).ifPresent(delivery -> delivery.noteServerProblem(error));
    }

    /** @return the delivery's status after this failure: PENDING (will retry) or FAILED */
    @Transactional
    public EmailDeliveryStatus markFailed(long deliveryId, String error) {
        return deliveries.findById(deliveryId)
                .map(delivery -> {
                    delivery.markFailedAttempt(error, Instant.now(clock));
                    return delivery.getStatus();
                })
                .orElse(EmailDeliveryStatus.FAILED);
    }

    /** The message, then a full link to the page, so the reader can open it from the email. */
    private String text(Notification notification) {
        if (notification.getLink() == null) {
            return notification.getMessage();
        }
        return notification.getMessage() + "\n\n" + frontendUrl + notification.getLink();
    }
}

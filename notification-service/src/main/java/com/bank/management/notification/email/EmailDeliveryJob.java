package com.bank.management.notification.email;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * Sends the emails that are due (DESIGN §10, task 4.11): up to 3 tries each, with a growing wait
 * between them, then FAILED. The in-app notification stays whatever happens to its email.
 *
 * <p>For each email: read it (one transaction), send it (no transaction), write the result (one
 * transaction). A failure only affects its own email; the others in the batch still go out.
 *
 * <p><b>At least once.</b> If the service dies after the mail server accepted an email but before
 * we wrote SENT, the email is sent again on the next run. The other choice (write "tried" first,
 * then send) could lose an email for good. A rare duplicate is the safer mistake for a bank
 * message like "your password changed".
 */
@Component
public class EmailDeliveryJob {
    private static final Logger log = LoggerFactory.getLogger(EmailDeliveryJob.class);

    /**
     * Small, because each email is a network call (up to 5 s each when the server is slow). The job
     * runs every 10 seconds, so a long queue still empties quickly.
     */
    static final int BATCH_SIZE = 50;

    private final EmailDeliveryRepository repository;
    private final EmailDeliveries deliveries;
    private final EmailSender sender;
    private final Clock clock;

    public EmailDeliveryJob(
            EmailDeliveryRepository repository, EmailDeliveries deliveries, EmailSender sender, Clock clock) {
        this.repository = repository;
        this.deliveries = deliveries;
        this.sender = sender;
        this.clock = clock;
    }

    public record Result(int sent, int failedAttempts) {
    }

    public Result run() {
        List<Long> ids = repository.findDueIds(Instant.now(clock), PageRequest.of(0, BATCH_SIZE));
        int sent = 0;
        int failed = 0;
        for (long id : ids) {
            Optional<EmailMessage> message = deliveries.prepare(id);
            if (message.isEmpty()) {
                continue;
            }
            try {
                sender.send(message.get());
            } catch (RuntimeException e) {
                failed++;
                EmailDeliveryStatus status = deliveries.markFailed(id, e.getMessage());
                if (status == EmailDeliveryStatus.FAILED) {
                    log.error("Email delivery {} FAILED after {} attempts: {}", id, EmailDelivery.MAX_ATTEMPTS,
                            e.getMessage());
                } else {
                    log.warn("Email delivery {} failed, will retry: {}", id, e.getMessage());
                }
                continue;
            }
            deliveries.markSent(id);
            sent++;
        }
        return new Result(sent, failed);
    }
}

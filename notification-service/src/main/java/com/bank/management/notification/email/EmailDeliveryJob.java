package com.bank.management.notification.email;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
 *
 * <p><b>Gentle with the mail server</b> (found in task 4.14, when Mailtrap refused a burst of 40):
 * <ul>
 *   <li>A pause of {@code banking.mail.min-interval} between two emails, because servers limit how
 *       many they take per second.
 *   <li>If the server itself can't take emails ({@link MailServerUnavailableException}), it's not
 *       this email's fault: the email keeps its tries, the run stops (the next emails would hit the
 *       same wall), and the job sends nothing for {@link #SERVER_PAUSE}. So while the server is down
 *       or over its limit, we knock once a minute, and no email ends FAILED because of it.
 * </ul>
 * The pause is kept in memory: we run one instance (§19), and if it restarts, one early knock costs
 * nothing.
 */
@Component
public class EmailDeliveryJob {
    private static final Logger log = LoggerFactory.getLogger(EmailDeliveryJob.class);

    /**
     * Small, because each email is a network call (up to 5 s each when the server is slow). The job
     * runs every 10 seconds, so a long queue still empties quickly.
     */
    static final int BATCH_SIZE = 50;

    /** How long the job leaves the server alone after it couldn't take an email. */
    static final Duration SERVER_PAUSE = Duration.ofMinutes(1);

    private final EmailDeliveryRepository repository;
    private final EmailDeliveries deliveries;
    private final EmailSender sender;
    private final Sleeper sleeper;
    private final Duration minInterval;
    private final Clock clock;

    /** Before this moment, {@link #run()} sends nothing. Only the job's own thread reads and writes it. */
    private volatile Instant pausedUntil = Instant.MIN;

    public EmailDeliveryJob(
            EmailDeliveryRepository repository,
            EmailDeliveries deliveries,
            EmailSender sender,
            Sleeper sleeper,
            @Value("${banking.mail.min-interval}") Duration minInterval,
            Clock clock) {
        this.repository = repository;
        this.deliveries = deliveries;
        this.sender = sender;
        this.sleeper = sleeper;
        this.minInterval = minInterval;
        this.clock = clock;
    }

    /**
     * @param serverUnavailable the server couldn't take emails: the run stopped there, and the job
     *                          now waits {@link #SERVER_PAUSE}
     */
    public record Result(int sent, int failedAttempts, boolean serverUnavailable) {
    }

    public Result run() {
        Instant now = Instant.now(clock);
        if (now.isBefore(pausedUntil)) {
            return new Result(0, 0, false);
        }
        List<Long> ids = repository.findDueIds(now, PageRequest.of(0, BATCH_SIZE));
        int sent = 0;
        int failed = 0;
        boolean first = true;
        for (long id : ids) {
            Optional<EmailMessage> message = deliveries.prepare(id);
            if (message.isEmpty()) {
                continue;
            }
            if (!first && !minInterval.isZero()) {
                sleeper.sleep(minInterval);
            }
            first = false;
            try {
                sender.send(message.get());
            } catch (MailServerUnavailableException e) {
                deliveries.noteServerProblem(id, e.getMessage());
                pausedUntil = Instant.now(clock).plus(SERVER_PAUSE);
                log.warn("Mail server can't take emails ({}); no try counted, next attempt in {}",
                        e.getMessage(), SERVER_PAUSE);
                return new Result(sent, failed, true);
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
        return new Result(sent, failed, false);
    }

    /**
     * Forget the pause. For tests (called after each one), so one test's "server down" can't
     * silence the next test's job.
     */
    public void resumeNow() {
        pausedUntil = Instant.MIN;
    }
}

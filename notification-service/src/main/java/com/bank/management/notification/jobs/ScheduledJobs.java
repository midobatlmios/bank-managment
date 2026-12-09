package com.bank.management.notification.jobs;

import com.bank.management.notification.email.EmailDeliveryJob;
import com.bank.management.notification.stream.NotificationStreams;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * When each job runs, each under its own ShedLock (DESIGN §5.6). The work lives in the job
 * classes; this class only says "when" and "only one at a time". Tests call the job classes.
 */
@Component
public class ScheduledJobs {
    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);

    private final EmailDeliveryJob emailDeliveryJob;
    private final NotificationStreams streams;

    public ScheduledJobs(EmailDeliveryJob emailDeliveryJob, NotificationStreams streams) {
        this.emailDeliveryJob = emailDeliveryJob;
        this.streams = streams;
    }

    /**
     * fixedDelay: the next run starts 10 s after this one <i>ends</i>, so a slow run never overlaps
     * itself. lockAtMostFor: 50 emails that each hit the three 5 s timeouts (connect, read, write) take about
     * 12 minutes, the very worst case.
     */
    @Scheduled(fixedDelayString = "${banking.mail.poll-interval}")
    @SchedulerLock(name = "emailDelivery", lockAtMostFor = "PT15M")
    public void sendEmails() {
        EmailDeliveryJob.Result result = emailDeliveryJob.run();
        if (result.sent() > 0 || result.failedAttempts() > 0) {
            log.info("Emails: {} sent, {} failed attempt(s)", result.sent(), result.failedAttempts());
        }
    }

    /**
     * A "ping" to every open stream (task 4.12). No ShedLock: each instance pings <i>its own</i>
     * streams, so every instance must run it.
     */
    @Scheduled(fixedRate = 25_000)
    public void pingStreams() {
        streams.heartbeat();
    }
}

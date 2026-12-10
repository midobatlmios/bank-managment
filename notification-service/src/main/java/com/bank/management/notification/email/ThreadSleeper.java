package com.bank.management.notification.email;

import java.time.Duration;
import org.springframework.stereotype.Component;

/** The real {@link Sleeper}: the job's own thread waits. */
@Component
public class ThreadSleeper implements Sleeper {
    @Override
    public void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            // The service is stopping: keep the flag so the job ends quickly.
            Thread.currentThread().interrupt();
        }
    }
}

package com.bank.management.notification.test;

import com.bank.management.notification.email.Sleeper;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The {@link Sleeper} every Spring test gets ({@code @Primary}): it doesn't wait, it remembers each
 * pause asked for. Emptied after every test by {@link TestClockResetListener}.
 */
@Component
@Primary
@Profile("test")
public class TestSleeper implements Sleeper {
    private final List<Duration> pauses = new CopyOnWriteArrayList<>();

    @Override
    public void sleep(Duration duration) {
        pauses.add(duration);
    }

    public List<Duration> pauses() {
        return List.copyOf(pauses);
    }

    public void reset() {
        pauses.clear();
    }
}

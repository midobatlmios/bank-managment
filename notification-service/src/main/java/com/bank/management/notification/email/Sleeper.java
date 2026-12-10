package com.bank.management.notification.email;

import java.time.Duration;

/**
 * Waits. An interface so tests can record the pauses instead of really waiting (a test that sleeps
 * 2 s per email would be slow, and still not prove the pause was asked for).
 */
public interface Sleeper {
    void sleep(Duration duration);
}

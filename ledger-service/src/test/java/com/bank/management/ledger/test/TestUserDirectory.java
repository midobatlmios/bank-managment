package com.bank.management.ledger.test;

import com.bank.management.ledger.directory.KycStatus;
import com.bank.management.ledger.directory.UserDirectoryClient;
import com.bank.management.ledger.directory.UserDirectoryStatus;
import com.bank.management.ledger.directory.UserDirectorySummary;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The user directory every Spring test gets ({@code @Primary}, so it wins over the HTTP client):
 * every user is ACTIVE and VERIFIED, unless a test says otherwise with {@link #answer}. It only
 * exists in the test code, so a running ledger can never "verify" everybody by mistake.
 */
@Component
@Primary
@Profile("test")
public class TestUserDirectory implements UserDirectoryClient {
    private final Map<Long, Supplier<UserDirectorySummary>> answers = new ConcurrentHashMap<>();

    /** Call {@link #reset()} afterwards: this bean is shared by all test classes. */
    public void answer(long userId, Supplier<UserDirectorySummary> answer) {
        answers.put(userId, answer);
    }

    public void reset() {
        answers.clear();
    }

    @Override
    public UserDirectorySummary getSummary(long userId) {
        return answers.getOrDefault(userId, () -> new UserDirectorySummary(
                userId, "User " + userId + ".", UserDirectoryStatus.ACTIVE, KycStatus.VERIFIED)).get();
    }
}

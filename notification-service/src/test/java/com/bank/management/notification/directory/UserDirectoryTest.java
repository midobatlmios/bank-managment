package com.bank.management.notification.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Task 4.7: the version rules of {@link UserDirectory} (DESIGN §10), called directly. The way
 * through RabbitMQ is in {@code UserDirectoryEventsTest}. Each test uses its own user id.
 */
@SpringBootTest
@ActiveProfiles("test")
class UserDirectoryTest {
    @Autowired
    private UserDirectory userDirectory;

    private long userId;

    @BeforeEach
    void newUser() {
        userId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
    }

    @Test
    void registeredUserIsAddedAsActive() {
        userDirectory.applyProfile(profile("amina@example.com", "Amina", "FR", "CUSTOMER"), 0);

        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, "amina@example.com", "Amina", "FR", "CUSTOMER", "ACTIVE"));
    }

    @Test
    void newerProfileIsApplied() {
        userDirectory.applyProfile(profile("amina@example.com", "Amina", "FR", "CUSTOMER"), 0);
        userDirectory.applyProfile(profile("amina@example.com", "Amina", "EN", "EMPLOYEE"), 3);

        assertThat(userDirectory.find(userId).orElseThrow())
                .returns("EN", DirectoryUser::language)
                .returns("EMPLOYEE", DirectoryUser::role);
    }

    /** The "Done when" of task 4.7: v2, then a late v1. */
    @Test
    void olderProfileArrivingLateIsIgnored() {
        userDirectory.applyProfile(profile("new@example.com", "Amina", "EN", "EMPLOYEE"), 2);
        userDirectory.applyProfile(profile("old@example.com", "Mina", "FR", "CUSTOMER"), 1);

        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, "new@example.com", "Amina", "EN", "EMPLOYEE", "ACTIVE"));
    }

    @Test
    void sameVersionTwiceChangesNothing() {
        userDirectory.applyProfile(profile("amina@example.com", "Amina", "FR", "CUSTOMER"), 2);
        userDirectory.applyProfile(profile("other@example.com", "Other", "EN", "ADMIN"), 2);

        assertThat(userDirectory.find(userId).orElseThrow().email()).isEqualTo("amina@example.com");
    }

    @Test
    void olderStatusArrivingLateIsIgnored() {
        userDirectory.applyProfile(profile("amina@example.com", "Amina", "FR", "CUSTOMER"), 0);
        userDirectory.applyStatus(status("ACTIVE", "LOCKED"), 2);
        userDirectory.applyStatus(status("LOCKED", "ACTIVE"), 1);

        assertThat(userDirectory.find(userId).orElseThrow().status()).isEqualTo("LOCKED");
    }

    /**
     * Why there are two versions: the status change (v3) and the profile change (v2) touch
     * different fields, so both must stay, whatever the order they arrive in.
     */
    @Test
    void newerStatusDoesNotHideAnOlderProfileChange() {
        userDirectory.applyProfile(profile("old@example.com", "Amina", "FR", "CUSTOMER"), 0);
        userDirectory.applyStatus(status("ACTIVE", "LOCKED"), 3);
        userDirectory.applyProfile(profile("new@example.com", "Amina", "FR", "CUSTOMER"), 2);

        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, "new@example.com", "Amina", "FR", "CUSTOMER", "LOCKED"));
    }

    /** The status change can be the first event we see; the profile fills in the rest later. */
    @Test
    void statusBeforeAnyProfile() {
        userDirectory.applyStatus(status("ACTIVE", "DISABLED"), 1);

        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, null, null, null, null, "DISABLED"));

        userDirectory.applyProfile(profile("amina@example.com", "Amina", "FR", "CUSTOMER"), 0);

        assertThat(userDirectory.find(userId)).contains(
                new DirectoryUser(userId, "amina@example.com", "Amina", "FR", "CUSTOMER", "DISABLED"));
    }

    @Test
    void unknownUserIsEmpty() {
        assertThat(userDirectory.find(userId)).isEmpty();
    }

    private UserProfileEvent profile(String email, String firstName, String language, String role) {
        return new UserProfileEvent(userId, email, firstName, language, role);
    }

    private UserStatusChangedEvent status(String oldStatus, String newStatus) {
        return new UserStatusChangedEvent(userId, oldStatus, newStatus);
    }
}

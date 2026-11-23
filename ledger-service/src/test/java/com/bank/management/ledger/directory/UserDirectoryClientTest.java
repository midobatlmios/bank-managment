package com.bank.management.ledger.directory;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class UserDirectoryClientTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(DevTestUserDirectoryConfiguration.class);

    @Test
    void devProfileInjectsStub() {
        contextRunner.withPropertyValues("spring.profiles.active=dev")
                .run(context -> {
                    assertThat(context).hasSingleBean(UserDirectoryClient.class);
                    assertThat(context.getBean(UserDirectoryClient.class).getSummary(15))
                            .isEqualTo(new UserDirectorySummary(
                                    15,
                                    "User 15.",
                                    UserDirectoryStatus.ACTIVE,
                                    KycStatus.VERIFIED));
                });
    }

    @Test
    void testProfileInjectsStub() {
        contextRunner.withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    assertThat(context).hasSingleBean(UserDirectoryClient.class);
                    assertThat(context.getBean(UserDirectoryClient.class).getSummary(7).displayName())
                            .isEqualTo("User 7.");
                });
    }

    @Test
    void otherProfilesDoNotInjectDevStub() {
        contextRunner.withPropertyValues("spring.profiles.active=prod")
                .run(context -> assertThat(context).doesNotHaveBean(UserDirectoryClient.class));
    }

    @Test
    void stubRejectsInvalidUserId() {
        DevTestUserDirectoryClient client = new DevTestUserDirectoryClient();

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> client.getSummary(0));
    }
}

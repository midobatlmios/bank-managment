package com.bank.management.auth.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TemporaryPasswordsTest {
    private final TemporaryPasswords passwords = new TemporaryPasswords();

    /** Every generated password passes the signup rules (§7), so the user can keep using the same rules later. */
    @Test
    void alwaysFollowsThePasswordRules() {
        for (int i = 0; i < 1_000; i++) {
            String password = passwords.generate();
            assertThat(password).hasSize(16)
                    .matches(".*\\p{Lu}.*")
                    .matches(".*\\p{Ll}.*")
                    .matches(".*\\d.*")
                    .doesNotContainAnyWhitespaces();
        }
    }

    @Test
    void noLookAlikeCharacters() {
        for (int i = 0; i < 1_000; i++) {
            assertThat(passwords.generate()).doesNotContain("0", "O", "1", "l", "I");
        }
    }

    @Test
    void neverTheSameTwice() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            seen.add(passwords.generate());
        }
        assertThat(seen).hasSize(1_000);
    }
}

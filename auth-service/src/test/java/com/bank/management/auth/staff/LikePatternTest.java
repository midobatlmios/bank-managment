package com.bank.management.auth.staff;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The search text is matched literally: LIKE's wildcards typed by staff are escaped. */
class LikePatternTest {

    @Test
    void wrapsLowerCasedTextInWildcards() {
        assertThat(UserAdminService.likePattern("  Benali ")).isEqualTo("%benali%");
    }

    @Test
    void escapesWildcardsAndTheEscapeCharacter() {
        assertThat(UserAdminService.likePattern("50%_a!")).isEqualTo("%50!%!_a!!%");
    }

    @Test
    void blankMeansNoFilter() {
        assertThat(UserAdminService.likePattern(null)).isNull();
        assertThat(UserAdminService.likePattern("   ")).isNull();
    }
}

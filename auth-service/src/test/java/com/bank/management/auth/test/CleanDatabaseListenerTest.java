package com.bank.management.auth.test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The safety lock: the listener must never wipe a real schema such as auth_db. */
class CleanDatabaseListenerTest {

    @Test
    void acceptsTestSchema() {
        assertThatCode(() -> CleanDatabaseListener.requireTestSchemaName("auth_test"))
                .doesNotThrowAnyException();
    }

    @Test
    void refusesRealSchema() {
        assertThatThrownBy(() -> CleanDatabaseListener.requireTestSchemaName("auth_db"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CleanDatabaseListener.requireTestSchemaName(null))
                .isInstanceOf(IllegalStateException.class);
    }
}

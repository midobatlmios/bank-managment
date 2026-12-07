package com.bank.management.auth.login;

import com.bank.management.auth.session.IssuedSession;

/**
 * The result of one login attempt, returned (not thrown) by {@link LoginAttempt}.
 *
 * <p>Why not throw from inside the transaction? A wrong password must <b>save</b> the higher
 * failure counter and then answer 401. An exception thrown out of a {@code @Transactional}
 * method rolls the transaction back, and the counter would never go up: unlimited guesses.
 * So the transaction returns what happened, commits, and only then {@link LoginService}
 * turns a failure into an exception.
 */
sealed interface LoginOutcome {
    record Success(IssuedSession session) implements LoginOutcome {
    }

    record InvalidCredentials() implements LoginOutcome {
    }

    /** Too many wrong passwords: try again later. */
    record TemporarilyLocked() implements LoginOutcome {
    }

    /** Locked or disabled by an admin (status not ACTIVE). */
    record NotActive() implements LoginOutcome {
    }
}

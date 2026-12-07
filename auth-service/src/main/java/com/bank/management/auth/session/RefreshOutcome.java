package com.bank.management.auth.session;

import com.bank.management.common.core.error.ErrorCode;

/**
 * The result of one refresh, returned (not thrown) by {@link SessionService#rotate}. Same reason
 * as for login: when a reused token is detected, revoking the family must be <b>committed</b>
 * before the client gets its 401. An exception thrown inside the transaction would roll the
 * revocation back, and the thief would keep the session.
 */
public sealed interface RefreshOutcome {
    record Rotated(IssuedSession session) implements RefreshOutcome {
    }

    record Rejected(ErrorCode code, String message) implements RefreshOutcome {
    }
}

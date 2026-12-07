package com.bank.management.auth.session;

import com.bank.management.auth.signup.AuthResponse;
import java.time.Instant;

/**
 * What a successful signup or login produces: the JSON body (with the access token) and the raw
 * refresh token, which the controller puts in the cookie. The raw refresh token exists only here,
 * in memory, for this one response; the database keeps its hash.
 */
public record IssuedSession(AuthResponse body, String refreshToken, Instant refreshTokenExpiresAt) {

    @Override
    public String toString() {
        return "IssuedSession[userId=" + body.user().id() + ", refreshToken=<hidden>]";
    }
}

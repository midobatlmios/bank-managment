package com.bank.management.auth.jwt;

import java.time.Instant;

/** A signed access token (the compact JWT string) and when it expires. */
public record AccessToken(String value, Instant expiresAt) {
}

package com.bank.management.notification.stream;

import java.time.Instant;

/** A one-time ticket for {@code GET /api/notifications/stream?ticket=}, valid until {@code expiresAt}. */
public record StreamTicketResponse(String ticket, Instant expiresAt) {
}

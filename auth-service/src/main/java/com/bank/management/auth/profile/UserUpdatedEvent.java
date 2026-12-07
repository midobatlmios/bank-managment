package com.bank.management.auth.profile;

/** Payload of {@code user.updated} (DESIGN §11): what notification-service keeps about a user. */
public record UserUpdatedEvent(long userId, String email, String firstName, String language) {
}

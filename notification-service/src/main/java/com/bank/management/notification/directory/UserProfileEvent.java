package com.bank.management.notification.directory;

/**
 * Payload of {@code user.registered} and {@code user.updated} (DESIGN §11): the same fields, always
 * all of them. Our own copy of auth-service's record: services share the catalogue, not classes.
 */
public record UserProfileEvent(long userId, String email, String firstName, String language, String role) {
}

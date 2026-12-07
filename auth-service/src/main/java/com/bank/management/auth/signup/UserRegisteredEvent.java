package com.bank.management.auth.signup;

/**
 * Payload of {@code user.registered} (DESIGN §11). notification-service uses it to send the
 * welcome email in the user's language. No phone, no national ID: consumers get only what they need.
 */
public record UserRegisteredEvent(
        long userId,
        String email,
        String firstName,
        String language,
        String role) {
}

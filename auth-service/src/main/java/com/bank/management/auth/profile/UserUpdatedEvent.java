package com.bank.management.auth.profile;

import com.bank.management.auth.user.User;

/**
 * Payload of {@code user.updated} (DESIGN §11): what notification-service keeps about a user. Sent
 * after a profile edit and after a role change, always with all the fields.
 */
public record UserUpdatedEvent(long userId, String email, String firstName, String language, String role) {
    public static UserUpdatedEvent from(User user) {
        return new UserUpdatedEvent(
                user.getId(), user.getEmail(), user.getFirstName(), user.getLanguage().name(), user.getRole().name());
    }
}

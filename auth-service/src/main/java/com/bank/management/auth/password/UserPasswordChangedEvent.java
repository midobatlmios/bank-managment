package com.bank.management.auth.password;

/**
 * Payload of {@code user.password-changed} (DESIGN §11). notification-service tells the user
 * "your password was changed", so they notice if it wasn't them. Nothing about the password itself.
 */
public record UserPasswordChangedEvent(long userId) {
}

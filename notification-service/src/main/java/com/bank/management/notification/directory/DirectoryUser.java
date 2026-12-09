package com.bank.management.notification.directory;

/**
 * One row of {@code user_directory}. email, firstName, language and role are {@code null} while we
 * only know the user's status (DESIGN §10).
 */
public record DirectoryUser(
        long userId, String email, String firstName, String language, String role, String status) {
}

package com.bank.management.auth.password;

import com.bank.management.auth.user.Language;

/**
 * Sends the password reset email. An interface so tests can swap in a fake that just records
 * the message (task 3.8), and the real one can stay plain SMTP.
 *
 * <p>Sent <b>directly</b> by auth-service, not through RabbitMQ and notification-service (DESIGN
 * §6.4): the email carries the raw reset token, which would otherwise sit in a queue and in
 * another service's database, where anyone with access could use it.
 */
public interface ResetEmailSender {
    void send(String toEmail, String firstName, Language language, String resetLink);
}

package com.bank.management.notification.email;

/**
 * Sends one email, or throws if it could not. An interface, so tests can put a fake sender in
 * place of the real SMTP one ({@link SmtpEmailSender}) and make it fail on purpose.
 */
public interface EmailSender {
    void send(EmailMessage message);
}

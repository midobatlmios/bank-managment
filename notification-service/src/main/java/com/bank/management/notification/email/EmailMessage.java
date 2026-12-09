package com.bank.management.notification.email;

/** One plain-text email, ready to send. */
public record EmailMessage(String to, String subject, String text) {
}

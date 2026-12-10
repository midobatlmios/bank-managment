package com.bank.management.notification.email;

/**
 * The mail server can't take emails right now: it can't be reached, or it answered "try later" /
 * "too many" (DESIGN §10). Not the fault of the email being sent, so {@link EmailDeliveryJob}
 * doesn't count it as one of the email's 3 tries.
 */
public class MailServerUnavailableException extends RuntimeException {
    public MailServerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

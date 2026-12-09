package com.bank.management.notification.stream;

/** The ticket is unknown, already used, or expired. */
class InvalidStreamTicketException extends RuntimeException {
    InvalidStreamTicketException() {
        super("The stream ticket is invalid, already used or expired");
    }
}

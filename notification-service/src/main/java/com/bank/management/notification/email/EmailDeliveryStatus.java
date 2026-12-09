package com.bank.management.notification.email;

/** Where an email is (DESIGN §10). SENT and FAILED are final: the job never touches them again. */
public enum EmailDeliveryStatus {
    PENDING,
    SENT,
    FAILED
}

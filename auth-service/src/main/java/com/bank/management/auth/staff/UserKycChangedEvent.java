package com.bank.management.auth.staff;

/** Payload of {@code user.kyc-changed} (DESIGN §11). */
public record UserKycChangedEvent(long userId, String kycStatus, String note) {
}

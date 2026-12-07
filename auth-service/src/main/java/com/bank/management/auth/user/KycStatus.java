package com.bank.management.auth.user;

/** Stored as text in {@code users}; the values match the CHECK constraint in V1. */
public enum KycStatus {
    PENDING, VERIFIED, REJECTED
}

package com.bank.management.notification.broadcast;

/** Who a broadcast is for. The same names as auth-service's roles, and as {@code user_directory.role}. */
public enum BroadcastRole {
    CUSTOMER,
    EMPLOYEE,
    ADMIN
}

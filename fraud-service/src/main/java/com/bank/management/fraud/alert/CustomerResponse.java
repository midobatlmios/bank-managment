package com.bank.management.fraud.alert;

/** The customer's answer to "Was this you?" (DESIGN §9). Given once. */
public enum CustomerResponse {
    /** "Yes, it was me." Staff still resolve the alert. */
    CONFIRMED_BY_CUSTOMER,
    /** "No, it wasn't me." The alert becomes CRITICAL and the account is frozen. */
    DENIED_BY_CUSTOMER
}

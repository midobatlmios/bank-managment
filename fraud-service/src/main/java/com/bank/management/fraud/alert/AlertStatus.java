package com.bank.management.fraud.alert;

/**
 * Where an alert is in its life (DESIGN §9).
 *
 * <pre>
 * OPEN ──assign──► INVESTIGATING ──resolve──► CONFIRMED_FRAUD | FALSE_POSITIVE
 *   └─────────────────resolve──────────────────┘
 * </pre>
 */
public enum AlertStatus {
    OPEN,
    INVESTIGATING,
    CONFIRMED_FRAUD,
    FALSE_POSITIVE;

    /** Resolved alerts are final: nothing changes them any more. */
    public boolean isResolved() {
        return this == CONFIRMED_FRAUD || this == FALSE_POSITIVE;
    }
}

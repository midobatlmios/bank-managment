package com.bank.management.ledger.fraud;

public class FraudUnavailableException extends RuntimeException {
    public FraudUnavailableException(String message) {
        super(message);
    }

    public FraudUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

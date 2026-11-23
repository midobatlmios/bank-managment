package com.bank.management.ledger.fraud;

public interface FraudClient {
    FraudCheckResponse check(FraudCheckRequest request) throws FraudUnavailableException;
}

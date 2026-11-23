package com.bank.management.ledger.fraud;

import java.util.List;

final class DevFraudClient implements FraudClient {
    private static final FraudCheckResponse ALLOW = new FraudCheckResponse(
            FraudDecision.ALLOW,
            0,
            List.of());

    @Override
    public FraudCheckResponse check(FraudCheckRequest request) {
        return ALLOW;
    }
}

package com.bank.management.ledger.fraud;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * fraud-service's pre-check, written as an interface: Spring generates the HTTP code
 * ({@code @HttpExchange} client), the mirror image of fraud's controller (DESIGN §9).
 */
interface FraudApi {
    @PostExchange("/internal/fraud/check")
    FraudCheckResponse check(@RequestBody FraudCheckRequest request);
}

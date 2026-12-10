package com.bank.management.fraud.check;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /internal/fraud/check}: the ledger asks before moving money (DESIGN §8.5 step 5, §9).
 * Only the ledger's service key opens it ({@code SecurityConfiguration}); the gateway never routes
 * {@code /internal/**}.
 */
@RestController
class FraudCheckController {
    private final FraudCheckService service;

    FraudCheckController(FraudCheckService service) {
        this.service = service;
    }

    @PostMapping("/internal/fraud/check")
    FraudCheckResponse check(@Valid @RequestBody FraudCheckRequest request) {
        return service.check(request);
    }
}

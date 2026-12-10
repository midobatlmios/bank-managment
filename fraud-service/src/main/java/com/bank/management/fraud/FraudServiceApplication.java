package com.bank.management.fraud;

import com.bank.management.common.web.error.GlobalExceptionHandler;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.bank.management.common.web.outbox.OutboxService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * fraud-service: rules, risk scoring and alerts (DESIGN §9). Port 8083, schema fraud_db.
 *
 * <p>The ledger asks it one question before each transfer ("is this risky?"), over HTTP, because the
 * answer is needed right now. Everything else goes through events: it learns how transfers ended
 * ({@code transfer.*}) and tells the ledger about alerts ({@code fraud.alert.*}).
 */
@SpringBootApplication
@Import({GlobalExceptionHandler.class, CorrelationIdFilter.class, OutboxService.class})
public class FraudServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(FraudServiceApplication.class, args);
    }
}

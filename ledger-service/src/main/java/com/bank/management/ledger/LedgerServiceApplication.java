package com.bank.management.ledger;

import com.bank.management.common.web.error.GlobalExceptionHandler;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.outbox.OutboxService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({GlobalExceptionHandler.class, CorrelationIdFilter.class, AuditService.class, OutboxService.class})
public class LedgerServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(LedgerServiceApplication.class, args);
    }
}

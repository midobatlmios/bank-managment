package com.bank.management.auth;

import com.bank.management.common.web.audit.AuditService;
import com.bank.management.common.web.error.GlobalExceptionHandler;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.bank.management.common.web.outbox.OutboxService;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/**
 * auth-service: users, credentials, tokens, roles, KYC status (DESIGN §7). Port 8081, schema auth_db.
 *
 * <p>The common-web beans are imported one by one, like in ledger-service, instead of scanning
 * the whole {@code common.web} package: each service sees exactly which shared pieces it uses.
 */
@SpringBootApplication
@Import({GlobalExceptionHandler.class, CorrelationIdFilter.class, AuditService.class, OutboxService.class})
public class AuthServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}

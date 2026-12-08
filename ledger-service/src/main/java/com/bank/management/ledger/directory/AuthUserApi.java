package com.bank.management.ledger.directory;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;

/**
 * auth-service's internal API, written as an interface: Spring generates the HTTP code
 * ({@code @HttpExchange} client). The mirror image of a controller.
 */
interface AuthUserApi {
    @GetExchange("/internal/users/{id}/summary")
    UserDirectorySummary getSummary(@PathVariable("id") long id);
}

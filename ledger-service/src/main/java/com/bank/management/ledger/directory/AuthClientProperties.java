package com.bank.management.ledger.directory;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How the ledger calls auth-service, under {@code banking.auth-client}.
 *
 * @param serviceKey {@code SERVICE_KEY_LEDGER_TO_AUTH}, the same value auth-service has
 * @param connectTimeout how long to wait for a connection
 * @param readTimeout how long to wait for the answer
 */
@ConfigurationProperties("banking.auth-client")
public record AuthClientProperties(
        String baseUrl,
        String serviceKey,
        @DefaultValue("500ms") Duration connectTimeout,
        @DefaultValue("2s") Duration readTimeout) {

    /** A record prints all its fields by default; the key must never reach a log. */
    @Override
    public String toString() {
        return "AuthClientProperties[baseUrl=" + baseUrl + ", serviceKey=***, connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + "]";
    }
}

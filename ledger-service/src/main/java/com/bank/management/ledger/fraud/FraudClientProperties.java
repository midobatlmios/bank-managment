package com.bank.management.ledger.fraud;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How the ledger calls fraud-service, under {@code banking.fraud-client} (DESIGN §8.5 step 5).
 *
 * @param serviceKey     {@code SERVICE_KEY_LEDGER_TO_FRAUD}, the same value fraud-service has
 * @param connectTimeout how long to wait for a connection. Short: both run on the same network
 * @param readTimeout    how long to wait for the answer: 800 ms, then the fail policy decides
 */
@ConfigurationProperties("banking.fraud-client")
public record FraudClientProperties(
        String baseUrl,
        String serviceKey,
        @DefaultValue("200ms") Duration connectTimeout,
        @DefaultValue("800ms") Duration readTimeout) {

    /** A record prints all its fields by default; the key must never reach a log. */
    @Override
    public String toString() {
        return "FraudClientProperties[baseUrl=" + baseUrl + ", serviceKey=***, connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + "]";
    }
}

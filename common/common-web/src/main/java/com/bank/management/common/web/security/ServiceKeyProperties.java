package com.bank.management.common.web.security;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which services may call this one, and what each may call (DESIGN §6.2), under
 * {@code banking.service-keys}:
 *
 * <pre>
 * banking:
 *   service-keys:
 *     callers:
 *       ledger-service:                        # the X-Service-Name value
 *         key: ${SERVICE_KEY_LEDGER_TO_AUTH:}  # the X-Service-Key value, from the environment
 *         endpoints:
 *           - GET /internal/users/{id}/summary
 * </pre>
 *
 * <p>A missing or short key stops the service at startup. Otherwise the mistake would only show
 * up later, as a 401 on the first call from the other service.
 *
 * @param callers caller name to its key and allowed endpoints; empty means nobody may call
 */
@ConfigurationProperties("banking.service-keys")
public record ServiceKeyProperties(Map<String, Caller> callers) {
    static final int MIN_KEY_LENGTH = 32;

    public ServiceKeyProperties {
        callers = callers == null ? Map.of() : Map.copyOf(callers);
        callers.forEach((name, caller) -> {
            if (caller.key() == null || caller.key().isBlank() || caller.key().length() < MIN_KEY_LENGTH) {
                // The message names the setting, never the value.
                throw new IllegalStateException("banking.service-keys.callers." + name
                        + ".key must be set and have at least " + MIN_KEY_LENGTH
                        + " characters (see README, 'Service keys')");
            }
        });
    }

    /**
     * @param key the shared secret
     * @param endpoints what this caller may call, each as {@code METHOD /path/pattern}
     */
    public record Caller(String key, List<String> endpoints) {
        public Caller {
            endpoints = endpoints == null ? List.of() : List.copyOf(endpoints);
        }

        /** A record prints all its fields by default; the key must never reach a log. */
        @Override
        public String toString() {
            return "Caller[key=***, endpoints=" + endpoints + "]";
        }
    }
}

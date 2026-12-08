package com.bank.management.common.web.security;

import com.bank.management.common.web.filter.CorrelationIdFilter;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * The calling side of {@link ServiceKeyFilter} (DESIGN §6.2): adds our name and key to every request
 * of one HTTP client, and passes on {@code X-Correlation-Id}, so one user action has the same id in
 * the logs of every service it touched.
 */
public final class ServiceCallInterceptor implements ClientHttpRequestInterceptor {
    private final String serviceName;
    private final String serviceKey;

    public ServiceCallInterceptor(String serviceName, String serviceKey) {
        if (serviceKey == null || serviceKey.isBlank() || serviceKey.length() < ServiceKeyProperties.MIN_KEY_LENGTH) {
            throw new IllegalStateException("The service key of " + serviceName + " must be set and have at least "
                    + ServiceKeyProperties.MIN_KEY_LENGTH + " characters (see README, 'Service keys')");
        }
        this.serviceName = serviceName;
        this.serviceKey = serviceKey;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        request.getHeaders().set(ServiceKeyFilter.SERVICE_NAME_HEADER, serviceName);
        request.getHeaders().set(ServiceKeyFilter.SERVICE_KEY_HEADER, serviceKey);
        String correlationId = MDC.get(CorrelationIdFilter.HEADER_NAME);
        if (correlationId != null) {
            request.getHeaders().set(CorrelationIdFilter.HEADER_NAME, correlationId);
        }
        return execution.execute(request, body);
    }
}

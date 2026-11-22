package com.bank.management.common.web.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {
    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void createsCorrelationIdAndMakesItAvailableDuringRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (chainRequest, chainResponse) -> {
            String correlationId = MDC.get(CorrelationIdFilter.HEADER_NAME);
            assertNotNull(correlationId);
            assertEquals(correlationId, chainRequest.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME));
            assertEquals(correlationId, ((HttpServletResponse) chainResponse)
                    .getHeader(CorrelationIdFilter.HEADER_NAME));
        });

        assertTrue(isUuid(response.getHeader(CorrelationIdFilter.HEADER_NAME)));
        assertNull(MDC.get(CorrelationIdFilter.HEADER_NAME));
    }

    @Test
    void preservesValidSuppliedIdAndRestoresExistingMdcValue() throws Exception {
        String suppliedId = "request-42:ledger";
        String previousId = "outer-request";
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER_NAME, suppliedId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MDC.put(CorrelationIdFilter.HEADER_NAME, previousId);

        filter.doFilter(request, response, (chainRequest, chainResponse) ->
                assertEquals(suppliedId, MDC.get(CorrelationIdFilter.HEADER_NAME)));

        assertEquals(suppliedId, response.getHeader(CorrelationIdFilter.HEADER_NAME));
        assertEquals(previousId, MDC.get(CorrelationIdFilter.HEADER_NAME));
    }

    @Test
    void replacesInvalidSuppliedId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER_NAME, "invalid id with spaces");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (chainRequest, chainResponse) -> {
        });

        assertTrue(isUuid(response.getHeader(CorrelationIdFilter.HEADER_NAME)));
    }

    private static boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}

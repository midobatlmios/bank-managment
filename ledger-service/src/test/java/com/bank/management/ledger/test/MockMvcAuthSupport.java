package com.bank.management.ledger.test;

import com.bank.management.ledger.security.DebugAuthenticationFilter;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

public final class MockMvcAuthSupport {
    private MockMvcAuthSupport() {
    }

    public static RequestPostProcessor asCustomer(long userId) {
        return request -> {
            request.addHeader(DebugAuthenticationFilter.USER_ID_HEADER, Long.toString(userId));
            request.addHeader(DebugAuthenticationFilter.ROLES_HEADER, "CUSTOMER");
            return request;
        };
    }

    public static RequestPostProcessor asEmployee(long userId) {
        return request -> {
            request.addHeader(DebugAuthenticationFilter.USER_ID_HEADER, Long.toString(userId));
            request.addHeader(DebugAuthenticationFilter.ROLES_HEADER, "EMPLOYEE");
            return request;
        };
    }

    public static RequestPostProcessor asAdmin(long userId) {
        return request -> {
            request.addHeader(DebugAuthenticationFilter.USER_ID_HEADER, Long.toString(userId));
            request.addHeader(DebugAuthenticationFilter.ROLES_HEADER, "ADMIN");
            return request;
        };
    }
}

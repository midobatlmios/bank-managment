package com.bank.management.notification.test;

import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** {@code mockMvc.perform(get(...).with(asCustomer(15)))}: sends a real signed token (see {@link TestTokens}). */
public final class MockMvcAuthSupport {
    private MockMvcAuthSupport() {
    }

    public static RequestPostProcessor asCustomer(long userId) {
        return withToken(TestTokens.valid(userId, "CUSTOMER"));
    }

    public static RequestPostProcessor asEmployee(long userId) {
        return withToken(TestTokens.valid(userId, "EMPLOYEE"));
    }

    public static RequestPostProcessor asAdmin(long userId) {
        return withToken(TestTokens.valid(userId, "ADMIN"));
    }

    public static RequestPostProcessor withToken(String token) {
        return request -> {
            request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            return request;
        };
    }
}

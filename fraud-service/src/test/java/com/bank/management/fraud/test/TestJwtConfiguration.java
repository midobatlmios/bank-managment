package com.bank.management.fraud.test;

import com.nimbusds.jose.JOSEException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Trusts {@link TestTokens#KEY} instead of downloading auth-service's key. Spring Boot sees this
 * decoder and doesn't create its own.
 *
 * <p>{@code @TestConfiguration}, so it is <b>not</b> picked up by itself: a test that calls the API
 * imports it. FraudServiceApplicationTests does not: it only checks that a call without a token is refused.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestJwtConfiguration {
    @Bean
    JwtDecoder testJwtDecoder() throws JOSEException {
        return NimbusJwtDecoder.withPublicKey(TestTokens.KEY.toRSAPublicKey()).build();
    }
}

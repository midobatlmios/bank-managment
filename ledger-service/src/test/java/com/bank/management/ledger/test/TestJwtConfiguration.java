package com.bank.management.ledger.test;

import com.nimbusds.jose.JOSEException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * The ledger's tests trust {@link TestTokens#KEY}. Spring Boot sees this decoder and doesn't create
 * the one that downloads the key from auth-service; {@code RemoteJwksTest} tests that one.
 *
 * <p>{@code @SpringBootTest} finds this class by itself; a {@code @WebMvcTest} has to import it.
 */
@Configuration(proxyBeanMethods = false)
@Profile("test")
public class TestJwtConfiguration {
    @Bean
    JwtDecoder testJwtDecoder() throws JOSEException {
        return NimbusJwtDecoder.withPublicKey(TestTokens.KEY.toRSAPublicKey()).build();
    }
}

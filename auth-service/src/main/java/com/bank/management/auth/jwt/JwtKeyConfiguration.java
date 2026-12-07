package com.bank.management.auth.jwt;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.nio.file.Path;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * The signing key and the encoder that uses it (DESIGN §6.1).
 *
 * <p>Fail fast: if {@code JWT_PRIVATE_KEY_PATH} is missing the service refuses to start, instead of
 * starting and failing on the first login.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JwtProperties.class)
public class JwtKeyConfiguration {

    @Bean
    RSAKey jwtSigningKey(JwtProperties properties) {
        if (properties.generateEphemeralKey()) {
            return RsaKeys.generate();
        }
        if (properties.privateKeyPath() == null || properties.privateKeyPath().isBlank()) {
            throw new IllegalStateException(
                    "Set JWT_PRIVATE_KEY_PATH to the RSA private key file (see README, 'JWT signing key')");
        }
        return RsaKeys.load(Path.of(properties.privateKeyPath()));
    }

    /**
     * Checks access tokens on {@code /api/**} (task 3.6): signature with our own public key, and
     * expiry. Other services fetch that public key from the JWKS endpoint; auth-service already
     * has it in memory, so it doesn't call itself over HTTP.
     */
    @Bean
    JwtDecoder jwtDecoder(RSAKey jwtSigningKey) throws JOSEException {
        return NimbusJwtDecoder.withPublicKey(jwtSigningKey.toRSAPublicKey()).build();
    }

    /** NimbusJwtEncoder picks the key from this set; with one key, it always picks that one. */
    @Bean
    JwtEncoder jwtEncoder(RSAKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwtSigningKey)));
    }
}

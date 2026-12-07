package com.bank.management.auth.crypto;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Password hashing and national ID keys. Missing keys stop the service at startup (fail fast). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NationalIdProperties.class)
public class CryptoConfiguration {

    /**
     * BCrypt, strength 12 (DESIGN §6.4): 2^12 rounds, about a quarter of a second per hash.
     * Slow on purpose: a login waits 0.25 s once, but an attacker who steals the table has to pay
     * that for every single guess. BCrypt also adds a random salt to each hash, so two users with
     * the same password get different hashes.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    NationalIdCipher nationalIdCipher(NationalIdProperties properties) {
        if (properties.generateEphemeralKeys()) {
            return NationalIdCipher.withRandomKeys();
        }
        return NationalIdCipher.fromBase64(properties.aesKey(), properties.hmacKey());
    }
}

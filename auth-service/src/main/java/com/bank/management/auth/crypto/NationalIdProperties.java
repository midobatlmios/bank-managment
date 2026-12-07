package com.bank.management.auth.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Keys that protect national IDs (DESIGN §6.4), under {@code banking.national-id}. Both are
 * Base64 strings of 32 random bytes, from environment variables; never committed.
 *
 * @param aesKey {@code NATIONAL_ID_AES_KEY}: encrypts the ID so it can be read back.
 * @param hmacKey {@code NATIONAL_ID_HMAC_KEY}: makes the fingerprint used for the uniqueness check.
 *     A separate key on purpose: one key, one job (see {@link NationalIdCipher}).
 * @param generateEphemeralKeys test profile only: fresh random keys in memory.
 */
@ConfigurationProperties("banking.national-id")
public record NationalIdProperties(
        String aesKey,
        String hmacKey,
        @DefaultValue("false") boolean generateEphemeralKeys) {
}

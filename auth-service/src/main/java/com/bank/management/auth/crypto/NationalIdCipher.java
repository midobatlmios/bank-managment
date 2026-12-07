package com.bank.management.auth.crypto;

import com.bank.management.common.core.mask.Mask;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Protects national IDs at rest (DESIGN §6.4). Two columns, two jobs:
 *
 * <ul>
 *   <li><b>{@code national_id_enc}: AES-256-GCM</b>, to read the ID back when it's really needed.
 *       GCM uses a new random IV (nonce) every time, so the same ID encrypts to different bytes
 *       each time. That's what makes it safe: nobody can spot two users with the same ID by
 *       comparing ciphertexts. GCM also adds a tag, so a modified ciphertext fails to decrypt
 *       instead of silently giving a wrong ID.</li>
 *   <li><b>{@code national_id_hmac}: HMAC-SHA256</b>, to check uniqueness. Because of the random
 *       IV, the ciphertext can't be UNIQUE in the database. The HMAC is deterministic (same ID,
 *       same key → same 32 bytes), so it can. Why not a plain SHA-256? IDs are short and follow a
 *       pattern: an attacker with the table could hash every possible ID and match them. With
 *       an HMAC they would also need the secret key.</li>
 * </ul>
 *
 * <p>The ID is normalized first (trimmed, upper case): "ab123456" and "AB123456" are the same ID
 * and must collide in the uniqueness check.
 *
 * <p>Stored format of {@code national_id_enc}: 12-byte IV, then the ciphertext with its 16-byte tag.
 */
public class NationalIdCipher {
    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final SecretKeySpec aesKey;
    private final SecretKeySpec hmacKey;
    private final SecureRandom random = new SecureRandom();

    public NationalIdCipher(byte[] aesKey, byte[] hmacKey) {
        requireKeyLength(aesKey, "NATIONAL_ID_AES_KEY");
        requireKeyLength(hmacKey, "NATIONAL_ID_HMAC_KEY");
        if (Arrays.equals(aesKey, hmacKey)) {
            throw new IllegalStateException("NATIONAL_ID_AES_KEY and NATIONAL_ID_HMAC_KEY must be different keys");
        }
        this.aesKey = new SecretKeySpec(aesKey, "AES");
        this.hmacKey = new SecretKeySpec(hmacKey, HMAC_SHA256);
    }

    /** Reads both keys from Base64 configuration values. */
    public static NationalIdCipher fromBase64(String aesKey, String hmacKey) {
        return new NationalIdCipher(decode(aesKey, "NATIONAL_ID_AES_KEY"), decode(hmacKey, "NATIONAL_ID_HMAC_KEY"));
    }

    /** Two new random keys. Tests only. */
    public static NationalIdCipher withRandomKeys() {
        SecureRandom random = new SecureRandom();
        byte[] aes = new byte[KEY_BYTES];
        byte[] hmac = new byte[KEY_BYTES];
        random.nextBytes(aes);
        random.nextBytes(hmac);
        return new NationalIdCipher(aes, hmac);
    }

    public static String normalize(String nationalId) {
        return nationalId.trim().toUpperCase(Locale.ROOT);
    }

    public byte[] encrypt(String nationalId) {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(normalize(nationalId).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(IV_BYTES + ciphertext.length).put(iv).put(ciphertext).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot encrypt the national ID", e);
        }
    }

    public String decrypt(byte[] stored) {
        if (stored == null || stored.length <= IV_BYTES) {
            throw new IllegalArgumentException("Not an encrypted national ID");
        }
        try {
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES));
            byte[] plain = cipher.doFinal(stored, IV_BYTES, stored.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            // Wrong key, or the bytes were changed: GCM's tag check refuses both.
            throw new IllegalStateException("Cannot decrypt the national ID", e);
        }
    }

    /** For display: decrypted and masked ({@code ******56}), or null when there is no national ID. */
    public String masked(byte[] stored) {
        return stored == null ? null : Mask.nationalId(decrypt(stored));
    }

    public byte[] fingerprint(String nationalId) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(hmacKey);
            return mac.doFinal(normalize(nationalId).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot compute the national ID fingerprint", e);
        }
    }

    private static byte[] decode(String base64, String name) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException("Set " + name + " (32 random bytes, Base64; see README)");
        }
        try {
            return Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " is not valid Base64", e);
        }
    }

    private static void requireKeyLength(byte[] key, String name) {
        if (key == null || key.length != KEY_BYTES) {
            throw new IllegalStateException(name + " must be exactly " + KEY_BYTES + " bytes (Base64 of 32 random bytes)");
        }
    }
}

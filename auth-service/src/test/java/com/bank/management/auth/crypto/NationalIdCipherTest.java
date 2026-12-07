package com.bank.management.auth.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class NationalIdCipherTest {
    private final NationalIdCipher cipher = NationalIdCipher.withRandomKeys();

    @Test
    void encryptsAndDecryptsBackToTheNormalizedId() {
        assertThat(cipher.decrypt(cipher.encrypt(" ab123456 "))).isEqualTo("AB123456");
    }

    /** Random IV: the same ID never gives the same bytes, so ciphertexts reveal nothing. */
    @Test
    void sameIdEncryptsDifferentlyEachTime() {
        assertThat(cipher.encrypt("AB123456")).isNotEqualTo(cipher.encrypt("AB123456"));
    }

    @Test
    void ciphertextDoesNotContainThePlainId() {
        String stored = new String(cipher.encrypt("AB123456"), StandardCharsets.ISO_8859_1);

        assertThat(stored).doesNotContain("AB123456");
    }

    /** The fingerprint is what makes the uniqueness check possible: same ID, same bytes. */
    @Test
    void fingerprintIsDeterministicAndIgnoresCaseAndSpaces() {
        assertThat(cipher.fingerprint("ab123456 ")).isEqualTo(cipher.fingerprint("AB123456")).hasSize(32);
        assertThat(cipher.fingerprint("AB123457")).isNotEqualTo(cipher.fingerprint("AB123456"));
    }

    /** Without the secret key the fingerprint can't be recomputed, unlike a plain SHA-256. */
    @Test
    void fingerprintDependsOnTheKey() {
        assertThat(NationalIdCipher.withRandomKeys().fingerprint("AB123456"))
                .isNotEqualTo(cipher.fingerprint("AB123456"));
    }

    /** GCM's tag: changed bytes are refused, never decrypted to a wrong ID. */
    @Test
    void tamperedCiphertextIsRefused() {
        byte[] stored = cipher.encrypt("AB123456");
        stored[stored.length - 1] ^= 1;

        assertThatThrownBy(() -> cipher.decrypt(stored)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anotherKeyCannotDecrypt() {
        byte[] stored = cipher.encrypt("AB123456");

        assertThatThrownBy(() -> NationalIdCipher.withRandomKeys().decrypt(stored))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void keysMustBe32BytesAndDifferent() {
        String key16 = Base64.getEncoder().encodeToString(new byte[16]);
        String keyA = Base64.getEncoder().encodeToString(filled(1));
        String keyB = Base64.getEncoder().encodeToString(filled(2));

        assertThatThrownBy(() -> NationalIdCipher.fromBase64(key16, keyB)).hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> NationalIdCipher.fromBase64(keyA, keyA)).hasMessageContaining("different");
        assertThatThrownBy(() -> NationalIdCipher.fromBase64("", keyB)).hasMessageContaining("NATIONAL_ID_AES_KEY");
        assertThatThrownBy(() -> NationalIdCipher.fromBase64(keyA, "not base64!")).hasMessageContaining("Base64");
        assertThat(NationalIdCipher.fromBase64(keyA, keyB).fingerprint("AB123456")).hasSize(32);
    }

    private static byte[] filled(int value) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) value);
        return key;
    }
}

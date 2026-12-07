package com.bank.management.auth.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.jwk.RSAKey;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Reading the private key file, and the kid derived from it. No Spring, no database. */
class RsaKeysTest {
    @TempDir
    Path dir;

    @Test
    void loadsPkcs8PemAndDerivesThePublicKey() throws Exception {
        RSAKey original = RsaKeys.generate();
        Path file = writePem(original.toPrivateKey());

        RSAKey loaded = RsaKeys.load(file);

        assertThat(loaded.isPrivate()).isTrue();
        assertThat(loaded.toRSAPublicKey()).isEqualTo(original.toRSAPublicKey());
        assertThat(loaded.getKeyID()).isEqualTo(original.getKeyID());
    }

    /** The kid is a hash of the public key: same file, same kid, after every restart. */
    @Test
    void kidIsStableForTheSameKeyAndDiffersForAnotherKey() throws Exception {
        Path file = writePem(RsaKeys.generate().toPrivateKey());

        String first = RsaKeys.load(file).getKeyID();
        String second = RsaKeys.load(file).getKeyID();

        assertThat(first).isEqualTo(second).isNotBlank();
        assertThat(RsaKeys.generate().getKeyID()).isNotEqualTo(first);
    }

    @Test
    void pkcs1FileGetsAClearMessage() {
        assertThatThrownBy(() -> RsaKeys.fromPem("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("openssl pkcs8");
    }

    @Test
    void publicKeyFileIsRejected() {
        assertThatThrownBy(() -> RsaKeys.fromPem("-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PKCS#8");
    }

    @Test
    void brokenContentIsRejected() {
        assertThatThrownBy(() -> RsaKeys.fromPem("-----BEGIN PRIVATE KEY-----\nnot base64!\n-----END PRIVATE KEY-----"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not a valid RSA private key");
    }

    @Test
    void keySmallerThan2048BitsIsRejected() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        Path file = writePem(generator.generateKeyPair().getPrivate());

        assertThatThrownBy(() -> RsaKeys.load(file))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2048");
    }

    @Test
    void missingFileIsRejected() {
        assertThatThrownBy(() -> RsaKeys.load(dir.resolve("nope.pem")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot read");
    }

    /** Fail fast at startup when JWT_PRIVATE_KEY_PATH is not set. */
    @Test
    void startupFailsWithoutAKeyPath() {
        JwtProperties noPath = new JwtProperties(" ", Duration.ofMinutes(10), false);

        assertThatThrownBy(() -> new JwtKeyConfiguration().jwtSigningKey(noPath))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_PRIVATE_KEY_PATH");
    }

    private Path writePem(PrivateKey privateKey) throws Exception {
        // Java encodes RSA private keys as PKCS#8, the same format as `openssl genpkey`.
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(privateKey.getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Path file = Files.createTempFile(dir, "key", ".pem");
        Files.writeString(file, pem, StandardCharsets.US_ASCII);
        return file;
    }
}

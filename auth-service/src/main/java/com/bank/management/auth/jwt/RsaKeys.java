package com.bank.management.auth.jwt;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * Builds the signing key: the RSA key pair plus its {@code kid} (key id).
 *
 * <p><b>Only the private key file is needed.</b> An RSA private key in the usual "CRT" form also
 * holds the modulus and the public exponent, and those two numbers <i>are</i> the public key.
 * One file means the public and private halves can never get out of step.
 *
 * <p><b>kid = RFC 7638 thumbprint</b>: a SHA-256 hash of the public key. It is the same after every
 * restart, and it changes by itself when the key is replaced. A service that validates tokens
 * reads the {@code kid} in the token header and picks the matching key from the JWKS, so during a
 * key change the JWKS can list the old and the new key side by side.
 */
public final class RsaKeys {
    private static final String PKCS8_HEADER = "-----BEGIN PRIVATE KEY-----";
    private static final String PKCS1_HEADER = "-----BEGIN RSA PRIVATE KEY-----";

    private RsaKeys() {
    }

    /** Reads a PKCS#8 PEM file, as written by {@code openssl genpkey -algorithm RSA}. */
    public static RSAKey load(Path privateKeyPem) {
        String pem;
        try {
            pem = Files.readString(privateKeyPem, StandardCharsets.US_ASCII);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the JWT private key file " + privateKeyPem, e);
        }
        return fromPem(pem);
    }

    static RSAKey fromPem(String pem) {
        if (pem.contains(PKCS1_HEADER)) {
            throw new IllegalStateException("The JWT private key is in PKCS#1 format ('BEGIN RSA PRIVATE KEY'). "
                    + "Convert it: openssl pkcs8 -topk8 -nocrypt -in old.pem -out auth-private.pem");
        }
        if (!pem.contains(PKCS8_HEADER)) {
            throw new IllegalStateException("The JWT private key must be a PKCS#8 PEM file ('" + PKCS8_HEADER + "')");
        }
        String base64 = pem
                .replace(PKCS8_HEADER, "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            RSAPrivateCrtKey privateKey = (RSAPrivateCrtKey) keyFactory.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
            RSAPublicKey publicKey = (RSAPublicKey) keyFactory.generatePublic(
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            return toJwk(new KeyPair(publicKey, privateKey));
        } catch (GeneralSecurityException | IllegalArgumentException | ClassCastException e) {
            throw new IllegalStateException("The JWT private key file is not a valid RSA private key", e);
        }
    }

    /** A new 2048-bit key in memory. Used by tests only (see {@link JwtProperties}). */
    public static RSAKey generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return toJwk(generator.generateKeyPair());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot generate an RSA key", e);
        }
    }

    private static RSAKey toJwk(KeyPair keyPair) {
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        if (publicKey.getModulus().bitLength() < 2048) {
            throw new IllegalStateException("The JWT RSA key must be at least 2048 bits");
        }
        try {
            return new RSAKey.Builder(publicKey)
                    .privateKey(keyPair.getPrivate())
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .keyIDFromThumbprint()
                    .build();
        } catch (JOSEException e) {
            throw new IllegalStateException("Cannot compute the key id", e);
        }
    }
}

package com.bank.management.auth.jwt;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /.well-known/jwks.json}: the public signing key, in the standard JWK Set format
 * (RFC 7517). The gateway and the services point {@code jwk-set-uri} here.
 *
 * <p>{@code toPublicJWKSet()} is the important call: it drops the private parts of the key. Only
 * the modulus {@code n} and exponent {@code e} are published (a test checks there is no {@code d}).
 *
 * <p>Cached for 5 minutes: callers already cache keys by {@code kid}, and a short time keeps a
 * key change quick to reach them.
 */
@RestController
public class JwksController {
    private final Map<String, Object> publicJwks;

    public JwksController(RSAKey jwtSigningKey) {
        this.publicJwks = new JWKSet(jwtSigningKey).toPublicJWKSet().toJSONObject();
    }

    @GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> jwks() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofMinutes(5)).cachePublic())
                .body(publicJwks);
    }
}

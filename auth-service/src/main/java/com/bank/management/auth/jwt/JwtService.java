package com.bank.management.auth.jwt;

import com.nimbusds.jose.jwk.RSAKey;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues access tokens: JWTs signed with RS256, valid 10 minutes (DESIGN §6.1).
 *
 * <p><b>Why RS256 (a key pair) and not HS256 (one shared secret)</b>: with a shared secret, every
 * service that checks tokens could also <i>make</i> them, so one leaked service config would let
 * anyone forge an ADMIN token. With RS256 only auth-service holds the private key; the gateway and
 * the other services get the public key from the JWKS endpoint, which can check but never sign.
 *
 * <p>Claims: {@code sub} (user id), {@code email}, {@code roles}, {@code iat}, {@code exp},
 * {@code jti} (a unique id per token, useful in logs), and {@code pwdChange: true} only when the
 * user must change a temporary password. The header carries {@code kid}, the id of the key that
 * signed it.
 */
@Service
public class JwtService {
    private final JwtEncoder jwtEncoder;
    private final RSAKey signingKey;
    private final JwtProperties properties;
    private final Clock clock;

    public JwtService(JwtEncoder jwtEncoder, RSAKey jwtSigningKey, JwtProperties properties, Clock clock) {
        this.jwtEncoder = jwtEncoder;
        this.signingKey = jwtSigningKey;
        this.properties = properties;
        this.clock = clock;
    }

    public AccessToken issueAccessToken(AccessTokenSubject subject) {
        // JWT times are whole seconds; truncating keeps expiresAt equal to the "exp" in the token.
        Instant issuedAt = Instant.ofEpochSecond(clock.instant().getEpochSecond());
        Instant expiresAt = issuedAt.plus(properties.accessTokenTtl());

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .subject(Long.toString(subject.userId()))
                .claim("email", subject.email())
                .claim("roles", subject.roles().stream().sorted().toList())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString());
        if (subject.mustChangePassword()) {
            claims.claim("pwdChange", true);
        }

        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
                .keyId(signingKey.getKeyID())
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
        return new AccessToken(token, expiresAt);
    }
}

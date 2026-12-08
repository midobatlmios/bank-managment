package com.bank.management.ledger.security;

import static com.bank.management.ledger.test.ErrorBodyAssert.assertErrorBody;
import static com.bank.management.ledger.test.MockMvcAuthSupport.withToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.config.SecurityConfiguration;
import com.bank.management.ledger.test.SecurityTestController;
import com.bank.management.ledger.test.TestJwtConfiguration;
import com.bank.management.ledger.test.TestTokens;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Task 3.10: the ledger accepts only valid access tokens (DESIGN §6.1). Each refusal has its own test. */
@WebMvcTest(SecurityTestController.class)
@Import({SecurityConfiguration.class, LedgerSecurityExceptionHandler.class, TestJwtConfiguration.class})
@ActiveProfiles("test")
class AccessTokenTest {
    private static final String PATH = "/test/admin";

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void validTokenIsAccepted() throws Exception {
        mockMvc.perform(get(PATH).with(withToken(TestTokens.valid(1, "ADMIN")))).andExpect(status().isOk());
    }

    /** Its own code, so the frontend knows that a refresh will fix it. */
    @Test
    void expiredTokenIs401TokenExpired() throws Exception {
        assertRefused(TestTokens.expired(1, "ADMIN"), "TOKEN_EXPIRED");
    }

    /** Right claims, even the right key id, but signed by somebody else. */
    @Test
    void tokenSignedByAnotherKeyIs401() throws Exception {
        assertRefused(TestTokens.signedBy(TestTokens.newKey(TestTokens.KEY.getKeyID()), 1, "ADMIN"), "UNAUTHORIZED");
    }

    /** "alg: none": a token that says "I don't need a signature". */
    @Test
    void unsignedTokenIs401() throws Exception {
        assertRefused(new PlainJWT(TestTokens.claims(1, Instant.now(), "ADMIN").build()).serialize(), "UNAUTHORIZED");
    }

    /**
     * The classic RS256 → HS256 trick: sign with the <b>public</b> key, which everybody has, as if it
     * were a shared secret. A server that believes the token's own "alg" would accept it.
     */
    @Test
    void tokenSignedWithThePublicKeyAsASecretIs401() throws Exception {
        SignedJWT forged = new SignedJWT(
                new JWSHeader(JWSAlgorithm.HS256), TestTokens.claims(1, Instant.now(), "ADMIN").build());
        forged.sign(new MACSigner(TestTokens.KEY.toRSAPublicKey().getEncoded()));

        assertRefused(forged.serialize(), "UNAUTHORIZED");
    }

    @Test
    void garbageIs401() throws Exception {
        assertRefused("not.a.jwt", "UNAUTHORIZED");
    }

    /** The Phase 1 login headers are gone: they must mean nothing now. */
    @Test
    void oldDebugHeadersAreIgnored() throws Exception {
        assertErrorBody(mockMvc.perform(get(PATH)
                .header("X-Debug-User-Id", "1")
                .header("X-Debug-Roles", "ADMIN")).andReturn(), 401, "UNAUTHORIZED", PATH);
    }

    private void assertRefused(String token, String code) throws Exception {
        assertErrorBody(mockMvc.perform(get(PATH).with(withToken(token))).andReturn(), 401, code, PATH);
    }
}

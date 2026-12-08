package com.bank.management.notification.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.notification.test.TestTokens;
import com.nimbusds.jose.jwk.JWKSet;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 4.5: only valid access tokens get in (DESIGN §6.1), checked with a public key downloaded over
 * HTTP. A tiny local server plays auth-service's {@code /.well-known/jwks.json}.
 *
 * <p>The path has no endpoint on purpose: 404 means "security let the request through".
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AccessTokenTest {
    private static final String PATH = "/api/notifications/no-such-endpoint";
    private static final HttpServer AUTH = startAuthServer();
    private static volatile boolean authIsDown;

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void useOurAuthServer(DynamicPropertyRegistry registry) {
        registry.add("AUTH_JWKS_URI",
                () -> "http://127.0.0.1:" + AUTH.getAddress().getPort() + "/.well-known/jwks.json");
    }

    @BeforeEach
    void authIsUp() {
        authIsDown = false;
    }

    @AfterAll
    static void stopAuthServer() {
        AUTH.stop(0);
    }

    @Test
    void validTokenGetsThrough() throws Exception {
        expect(TestTokens.valid(1, "CUSTOMER"), 404, "NOT_FOUND");
    }

    /** Deny by default: nothing is open until a later task opens it on purpose. */
    @Test
    void noTokenIs401() throws Exception {
        mockMvc.perform(get(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void expiredTokenIs401TokenExpired() throws Exception {
        expect(TestTokens.expired(1, "CUSTOMER"), 401, "TOKEN_EXPIRED");
    }

    @Test
    void tokenSignedByAnotherKeyIs401() throws Exception {
        expect(TestTokens.signedBy(TestTokens.newKey(TestTokens.KEY.getKeyID()), 1, "ADMIN"), 401, "UNAUTHORIZED");
    }

    @Test
    void temporaryPasswordTokenIs403() throws Exception {
        expect(TestTokens.mustChangePassword(1, "EMPLOYEE"), 403, "FORBIDDEN");
    }

    /** We can't check the token, so we can't call it bad. The unknown key id forces a download. */
    @Test
    void authDownIs503() throws Exception {
        authIsDown = true;

        expect(TestTokens.signedBy(TestTokens.newKey("not-cached"), 1, "ADMIN"), 503, "SERVICE_UNAVAILABLE");
    }

    private void expect(String token, int status, String code) throws Exception {
        mockMvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.path").value(PATH));
    }

    private static HttpServer startAuthServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            byte[] jwks = new JWKSet(TestTokens.KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/.well-known/jwks.json", exchange -> {
                if (authIsDown) {
                    exchange.sendResponseHeaders(500, -1);
                } else {
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, jwks.length);
                    exchange.getResponseBody().write(jwks);
                }
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}

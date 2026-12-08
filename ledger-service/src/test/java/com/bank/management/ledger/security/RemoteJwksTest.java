package com.bank.management.ledger.security;

import static com.bank.management.ledger.test.ErrorBodyAssert.assertErrorBody;
import static com.bank.management.ledger.test.MockMvcAuthSupport.withToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.config.SecurityConfiguration;
import com.bank.management.ledger.test.SecurityTestController;
import com.bank.management.ledger.test.TestTokens;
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
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 3.10: the real setup from application.yml, where the ledger downloads the public key over
 * HTTP. A tiny local server plays auth-service's {@code /.well-known/jwks.json}. No
 * TestJwtConfiguration here, on purpose.
 */
@WebMvcTest(SecurityTestController.class)
@Import({SecurityConfiguration.class, LedgerSecurityExceptionHandler.class})
@ActiveProfiles("test")
class RemoteJwksTest {
    private static final String PATH = "/test/admin";
    private static final HttpServer AUTH = startAuthServer();
    private static volatile boolean authIsDown;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void pointTheLedgerAtOurServer(DynamicPropertyRegistry registry) {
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
    void checksTheTokenWithTheDownloadedKey() throws Exception {
        mockMvc.perform(get(PATH).with(withToken(TestTokens.valid(1, "ADMIN")))).andExpect(status().isOk());
    }

    @Test
    void keyThatAuthDoesNotPublishIs401() throws Exception {
        String token = TestTokens.signedBy(TestTokens.newKey("unknown-key"), 1, "ADMIN");

        assertErrorBody(mockMvc.perform(get(PATH).with(withToken(token))).andReturn(), 401, "UNAUTHORIZED", PATH);
    }

    /**
     * We can't check the token, so we can't say it's bad: 503, not 401 (the frontend would log the
     * user out) and not 500. An unknown key id forces a download even if the key is cached.
     */
    @Test
    void authDownIs503() throws Exception {
        authIsDown = true;
        String token = TestTokens.signedBy(TestTokens.newKey("not-cached"), 1, "ADMIN");

        assertErrorBody(mockMvc.perform(get(PATH).with(withToken(token))).andReturn(),
                503, "SERVICE_UNAVAILABLE", PATH);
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

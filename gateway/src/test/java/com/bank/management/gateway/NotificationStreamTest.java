package com.bank.management.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Tasks 4.5 and 4.12: the live stream (SSE) through the real gateway. The gateway's normal limit is 1 second in
 * this test, and a small server plays auth-service and notification-service. Not WireMock: it can't
 * hold a stream open and send the next line only when the test says so.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class NotificationStreamTest {
    private static final RSAKey KEY = newKey();
    private static final ExecutorService THREADS = Executors.newCachedThreadPool();
    private static final CountDownLatch FIRST_EVENT_ARRIVED = new CountDownLatch(1);
    private static final HttpServer SERVICE = startService();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        String baseUrl = "http://127.0.0.1:" + SERVICE.getAddress().getPort();
        registry.add("AUTH_JWKS_URI", () -> baseUrl + "/.well-known/jwks.json");
        registry.add("NOTIFICATION_BASE_URL", () -> baseUrl);
        registry.add("spring.cloud.gateway.server.webflux.httpclient.response-timeout", () -> "1s");
    }

    @AfterAll
    static void stop() {
        SERVICE.stop(0);
        THREADS.shutdownNow();
    }

    /**
     * Not buffered: the service sends the second event only after we have received the first one, so a
     * gateway that collects the answer before passing it on would wait for ever. Not timed out: three
     * silent seconds between the two, three times the normal limit.
     */
    @Test
    void streamIsNotBufferedAndNotTimedOut() throws Exception {
        // No token, like a browser's EventSource (task 4.12): the ticket replaces it.
        HttpResponse<InputStream> response = send(HttpRequest.newBuilder(uri("/api/notifications/stream?ticket=abc")));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("text/event-stream");

        try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertThat(lines.readLine()).isEqualTo("data:1");
            assertThat(lines.readLine()).isEmpty();
            FIRST_EVENT_ARRIVED.countDown();

            assertThat(lines.readLine()).isEqualTo("data:2");
        }
    }

    /** Only the stream is open without a token: getting a ticket still needs one (task 4.12). */
    @Test
    void ticketStillNeedsAToken() throws Exception {
        HttpResponse<InputStream> response = send(HttpRequest.newBuilder(uri("/api/notifications/stream-ticket"))
                .POST(HttpRequest.BodyPublishers.noBody()));

        assertThat(response.statusCode()).isEqualTo(401);
    }

    /** The limit is there, and it is about the start of the answer: a service that says nothing is cut off. */
    @Test
    void serviceThatDoesNotStartAnsweringIs503() throws Exception {
        assertThat(get("/api/notifications/my").statusCode()).isEqualTo(503);
    }

    private HttpResponse<InputStream> get(String path) throws Exception {
        return send(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token()));
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static HttpResponse<InputStream> send(HttpRequest.Builder request) throws Exception {
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    private static HttpServer startService() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            server.setExecutor(THREADS); // the default is one request at a time
            server.createContext("/.well-known/jwks.json", exchange -> {
                byte[] jwks = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, jwks.length);
                exchange.getResponseBody().write(jwks);
                exchange.close();
            });
            server.createContext("/api/notifications/stream", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0); // 0 = length unknown, send as it comes
                send(exchange, "data:1\n\n");
                if (await(FIRST_EVENT_ARRIVED)) {
                    silence();
                    send(exchange, "data:2\n\n");
                }
                exchange.close();
            });
            server.createContext("/api/notifications/my", exchange -> {
                silence();
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(HttpExchange exchange, String event) throws IOException {
        exchange.getResponseBody().write(event.getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
    }

    /** False = the client never confirmed, so the gateway is holding the event back. */
    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Three times the gateway's limit in this test. */
    private static void silence() {
        try {
            Thread.sleep(3_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String token() throws Exception {
        Instant now = Instant.now();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                new JWTClaimsSet.Builder().subject("15").claim("roles", List.of("CUSTOMER"))
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plus(Duration.ofMinutes(10))))
                        .build());
        jwt.sign(new RSASSASigner(KEY));
        return jwt.serialize();
    }
}

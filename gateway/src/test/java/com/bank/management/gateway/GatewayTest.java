package com.bank.management.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Task 3.12: the real gateway on a random port. WireMock servers play auth-service (with its
 * public key), ledger-service and notification-service, so each test can see what really arrived
 * behind the gateway. fraud-service plays a service that is down.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayTest {
    private static final String FRONTEND = "http://localhost:5173";
    private static final RSAKey KEY = newKey("test-key");

    @RegisterExtension
    static final WireMockExtension AUTH = service();

    @RegisterExtension
    static final WireMockExtension LEDGER = service();

    @RegisterExtension
    static final WireMockExtension NOTIFICATION = service();

    @LocalServerPort
    private int port;

    private WebTestClient client;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("AUTH_BASE_URL", AUTH::baseUrl);
        registry.add("AUTH_JWKS_URI", () -> AUTH.baseUrl() + "/.well-known/jwks.json");
        registry.add("LEDGER_BASE_URL", LEDGER::baseUrl);
        registry.add("NOTIFICATION_BASE_URL", NOTIFICATION::baseUrl);
        // Nothing listens on port 1: a service that is down.
        registry.add("FRAUD_BASE_URL", () -> "http://127.0.0.1:1");
        registry.add("FRONTEND_URL", () -> FRONTEND);
        registry.add("spring.cloud.gateway.server.webflux.httpclient.response-timeout", () -> "1s");
    }

    @BeforeEach
    void setUp() {
        client = WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + port)
                .responseTimeout(Duration.ofSeconds(20))
                .build();
        AUTH.stubFor(any(anyUrl()).willReturn(okJson("{\"from\":\"auth\"}")));
        LEDGER.stubFor(any(anyUrl()).willReturn(okJson("{\"from\":\"ledger\"}")));
        AUTH.stubFor(get(urlEqualTo("/.well-known/jwks.json"))
                .willReturn(okJson(new JWKSet(KEY.toPublicJWK()).toString())));
    }

    // ---------------------------------------------------------------- routes

    /** One path for every controller in the two services. */
    @ParameterizedTest
    @CsvSource({
        "auth, POST, /auth/change-password",
        "auth, GET, /api/users/me",
        "auth, PUT, /api/users/5/kyc",
        "auth, POST, /api/staff",
        "ledger, POST, /api/products",
        "ledger, POST, /api/accounts",
        "ledger, GET, /api/accounts/lookup?number=127001000000000000000109",
        "ledger, GET, /api/accounts/5/statement/export?from=2026-01-01&to=2026-01-31",
        "ledger, POST, /api/accounts/5/freezes/6/release",
        "ledger, POST, /api/transfers",
        "ledger, POST, /api/cash/deposits",
        "ledger, POST, /api/journal-entries/5/reverse",
        "ledger, GET, /api/admin/stats",
        "ledger, POST, /api/admin/reconciliation/run"})
    void sendsEachPathToItsService(String service, HttpMethod method, String path) {
        String token = token(KEY, Instant.now());

        client.method(method).uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.from").isEqualTo(service);

        // Path, query and token arrive unchanged: the service checks the token again.
        WireMockExtension target = service.equals("auth") ? AUTH : LEDGER;
        target.verify(1, anyRequestedFor(urlEqualTo(path)).withHeader("Authorization", equalTo("Bearer " + token)));
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /auth/signup", "POST, /auth/login", "POST, /auth/refresh", "POST, /auth/logout",
        "POST, /auth/forgot-password", "POST, /auth/reset-password", "GET, /api/products",
        "GET, /.well-known/jwks.json", "GET, /actuator/health"})
    void publicEndpointsNeedNoToken(HttpMethod method, String path) {
        client.method(method).uri(path).exchange().expectStatus().isOk();
    }

    @Test
    void bodyAndCookiesPassInBothDirections() {
        AUTH.stubFor(any(urlEqualTo("/auth/refresh")).willReturn(okJson("{}")
                .withHeader("Set-Cookie", "refresh=new; Path=/auth; HttpOnly; Secure; SameSite=Strict")));

        client.post().uri("/auth/refresh").cookie("refresh", "old")
                .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"a\":1}")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Set-Cookie", "refresh=new; Path=/auth; HttpOnly; Secure; SameSite=Strict");

        AUTH.verify(postRequestedFor(urlEqualTo("/auth/refresh"))
                .withHeader("Cookie", equalTo("refresh=old"))
                .withRequestBody(equalTo("{\"a\":1}")));
    }

    /** A service's own error answer isn't touched. */
    @Test
    void errorAnswersFromAServicePassThrough() {
        LEDGER.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(422)
                .withHeader("Content-Type", "application/json").withBody("{\"code\":\"INSUFFICIENT_FUNDS\"}")));

        authorized(HttpMethod.POST, "/api/transfers")
                .expectStatus().isEqualTo(422)
                .expectBody().json("{\"code\":\"INSUFFICIENT_FUNDS\"}");
    }

    // ---------------------------------------------------------------- service health (task 7B.15)

    /**
     * Each name asks its own service, not the ledger (whose /api/admin/** matches these paths too).
     * The token is not passed on: a service would check it, and could fail for a reason that has
     * nothing to do with its health.
     */
    @ParameterizedTest
    @ValueSource(strings = {"auth-service", "ledger-service", "notification-service"})
    void healthIsAskedAtThatServiceWithoutTheToken(String name) {
        WireMockExtension service = Map.of(
                "auth-service", AUTH, "ledger-service", LEDGER, "notification-service", NOTIFICATION).get(name);
        service.stubFor(get(urlEqualTo("/actuator/health")).willReturn(okJson("{\"status\":\"UP\"}")));

        authorized(HttpMethod.GET, "/api/admin/health/" + name)
                .expectStatus().isOk()
                .expectBody().json("{\"status\":\"UP\"}");

        service.verify(1, getRequestedFor(urlEqualTo("/actuator/health")).withHeader("Authorization", absent()));
    }

    /** Two ways to be down: nobody answers (fraud-service here), or the service itself says so. */
    @Test
    void healthOfAServiceThatIsDownIs503() {
        LEDGER.stubFor(get(urlEqualTo("/actuator/health")).willReturn(aResponse().withStatus(503)
                .withHeader("Content-Type", "application/json").withBody("{\"status\":\"DOWN\"}")));

        expectError(authorized(HttpMethod.GET, "/api/admin/health/fraud-service"),
                503, "SERVICE_UNAVAILABLE", "/api/admin/health/fraud-service");
        authorized(HttpMethod.GET, "/api/admin/health/ledger-service")
                .expectStatus().isEqualTo(503)
                .expectBody().json("{\"status\":\"DOWN\"}");
    }

    @Test
    void healthOfTheGatewayIsItsOwnAnswerWithoutDetails() {
        authorized(HttpMethod.GET, "/api/admin/health/api-gateway")
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components").doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"api-gateway", "auth-service"})
    void healthNeedsALogin(String name) {
        String path = "/api/admin/health/" + name;

        expectError(client.get().uri(path).exchange(), 401, "UNAUTHORIZED", path);

        AUTH.verify(0, anyRequestedFor(urlEqualTo("/actuator/health")));
    }

    // ---------------------------------------------------------------- tokens

    @Test
    void noTokenIs401AndNothingReachesTheService() {
        expectError(client.get().uri("/api/accounts/my").exchange(), 401, "UNAUTHORIZED", "/api/accounts/my");

        LEDGER.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    void expiredTokenIs401TokenExpired() {
        expectError(withToken(token(KEY, Instant.now().minus(Duration.ofMinutes(20)))),
                401, "TOKEN_EXPIRED", "/api/accounts/my");
    }

    @Test
    void forgedTokenIs401AndNothingReachesTheService() {
        expectError(withToken(token(newKey("test-key"), Instant.now())), 401, "UNAUTHORIZED", "/api/accounts/my");

        LEDGER.verify(0, anyRequestedFor(anyUrl()));
    }

    /** We can't check the token, so we can't call it bad. The unknown key id forces a download. */
    @Test
    void publicKeyNotAvailableIs503() {
        AUTH.stubFor(get(urlEqualTo("/.well-known/jwks.json")).willReturn(aResponse().withStatus(500)));

        expectError(withToken(token(newKey("not-cached"), Instant.now())),
                503, "SERVICE_UNAVAILABLE", "/api/accounts/my");
    }

    // ---------------------------------------------------------------- /internal

    @ParameterizedTest
    @ValueSource(strings = {"/internal/users/5/summary", "/internal/fraud/check", "/internal"})
    void internalPathsDoNotExistOutside(String path) {
        expectError(client.get().uri(path).exchange(), 404, "NOT_FOUND", path);
        expectError(authorized(HttpMethod.GET, path), 404, "NOT_FOUND", path);

        AUTH.verify(0, anyRequestedFor(urlEqualTo(path)));
    }

    /** "/auth/../internal": matches the /auth/** route, but a service could read it as /internal. */
    @ParameterizedTest
    @ValueSource(strings = {
        "/auth/%2e%2e/internal/users/5/summary", "/auth/..%2finternal/users/5/summary", "//internal/users/5/summary"})
    void pathTricksNeverReachTheService(String path) {
        int status = client.get().uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(KEY, Instant.now()))
                .exchange()
                .returnResult(String.class).getStatus().value();

        assertThat(status).isBetween(400, 499);
        assertThat(AUTH.findAll(anyRequestedFor(anyUrl())))
                .noneMatch(request -> request.getUrl().contains("internal"));
    }

    @Test
    void serviceKeyHeadersFromOutsideAreRemoved() {
        client.post().uri("/auth/login")
                .header("X-Service-Name", "ledger-service").header("X-Service-Key", "stolen")
                .exchange().expectStatus().isOk();

        AUTH.verify(postRequestedFor(urlEqualTo("/auth/login"))
                .withHeader("X-Service-Name", absent()).withHeader("X-Service-Key", absent()));
    }

    // ---------------------------------------------------------------- correlation id

    /** The service answers with the header too; the client must still see it only once. */
    @Test
    void passesTheCorrelationIdOnAndReturnsItOnce() {
        LEDGER.stubFor(any(anyUrl()).willReturn(okJson("{}").withHeader("X-Correlation-Id", "click-1")));

        client.get().uri("/api/products").header("X-Correlation-Id", "click-1").exchange()
                .expectHeader().valueEquals("X-Correlation-Id", "click-1");

        LEDGER.verify(anyRequestedFor(urlEqualTo("/api/products")).withHeader("X-Correlation-Id", equalTo("click-1")));
    }

    @Test
    void makesACorrelationIdWhenItIsMissingOrUnsafe() {
        for (String supplied : new String[] {null, "has spaces"}) {
            LEDGER.resetRequests();
            String returned = client.get().uri("/api/products")
                    .headers(headers -> {
                        if (supplied != null) {
                            headers.set("X-Correlation-Id", supplied);
                        }
                    })
                    .exchange().returnResult(String.class).getResponseHeaders().getFirst("X-Correlation-Id");

            assertThat(returned).matches("[0-9a-f-]{36}");
            LEDGER.verify(anyRequestedFor(anyUrl()).withHeader("X-Correlation-Id", equalTo(returned)));
        }
    }

    // ---------------------------------------------------------------- CORS

    /** What a browser asks before a POST with a token: no token in this request, so it must pass without one. */
    @Test
    void preflightFromTheFrontendIsAllowedWithCredentials() {
        preflight(FRONTEND)
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", FRONTEND)
                .expectHeader().valueEquals("Access-Control-Allow-Credentials", "true");
    }

    @Test
    void preflightFromAnotherWebsiteIsRefused() {
        preflight("http://evil.example")
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }

    /** Without the CORS headers on errors too, the frontend couldn't even read "TOKEN_EXPIRED". */
    @Test
    void errorsAreReadableByTheFrontend() {
        client.get().uri("/api/accounts/my").header(HttpHeaders.ORIGIN, FRONTEND).exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", FRONTEND);
    }

    // ---------------------------------------------------------------- rate limits (details: RateLimitFilterTest)

    /** A gateway of its own for this limit would be slow, so it uses a user id no other test uses. */
    @Test
    void the21stLookupIs429AndDoesNotReachTheLedger() {
        String path = "/api/accounts/lookup";
        for (int i = 0; i < 20; i++) {
            lookup("77").expectStatus().isOk();
        }

        expectError(lookup("77")
                .expectHeader().exists("Retry-After")
                .expectHeader().valueEquals("Access-Control-Allow-Origin", FRONTEND), 429, "RATE_LIMITED", path);

        LEDGER.verify(20, anyRequestedFor(urlEqualTo(path + "?number=1")));
        lookup("78").expectStatus().isOk();
    }

    private WebTestClient.ResponseSpec lookup(String userId) {
        return client.get().uri("/api/accounts/lookup?number=1")
                .header(HttpHeaders.ORIGIN, FRONTEND)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(KEY, Instant.now(), userId))
                .exchange();
    }

    // ---------------------------------------------------------------- errors of the gateway itself

    @Test
    void unknownPathIs404() {
        expectError(authorized(HttpMethod.GET, "/api/nothing"), 404, "NOT_FOUND", "/api/nothing");
    }

    @Test
    void serviceDownIs503() {
        expectError(authorized(HttpMethod.GET, "/api/fraud/alerts"), 503, "SERVICE_UNAVAILABLE", "/api/fraud/alerts");
    }

    @Test
    void slowServiceIs503() {
        LEDGER.stubFor(any(anyUrl()).willReturn(okJson("{}").withFixedDelay(3_000)));

        expectError(authorized(HttpMethod.GET, "/api/accounts/my"), 503, "SERVICE_UNAVAILABLE", "/api/accounts/my");
    }

    @Test
    void brokenConnectionIs503() {
        LEDGER.stubFor(any(anyUrl()).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

        expectError(authorized(HttpMethod.GET, "/api/accounts/my"), 503, "SERVICE_UNAVAILABLE", "/api/accounts/my");
    }

    // ---------------------------------------------------------------- helpers

    private WebTestClient.ResponseSpec preflight(String origin) {
        return client.options().uri("/api/transfers")
                .header(HttpHeaders.ORIGIN, origin)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type,idempotency-key")
                .exchange();
    }

    private WebTestClient.ResponseSpec authorized(HttpMethod method, String path) {
        return client.method(method).uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(KEY, Instant.now()))
                .exchange();
    }

    private WebTestClient.ResponseSpec withToken(String token) {
        return client.get().uri("/api/accounts/my").header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
    }

    /** The standard body (DESIGN §12), with the same correlation id in the body and the header. */
    private static void expectError(WebTestClient.ResponseSpec response, int status, String code, String path) {
        String[] header = new String[1];
        response.expectStatus().isEqualTo(status)
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectHeader().value("X-Correlation-Id", value -> header[0] = value)
                .expectBody()
                .jsonPath("$.code").isEqualTo(code)
                .jsonPath("$.message").isNotEmpty()
                .jsonPath("$.timestamp").isNotEmpty()
                .jsonPath("$.path").isEqualTo(path)
                .jsonPath("$.errors").isArray()
                .jsonPath("$.correlationId").value(id -> assertThat(id).isEqualTo(header[0]));
    }

    private static WireMockExtension service() {
        return WireMockExtension.newInstance()
                .options(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"))
                .build();
    }

    private static RSAKey newKey(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String token(RSAKey key, Instant issuedAt) {
        return token(key, issuedAt, "15");
    }

    private static String token(RSAKey key, Instant issuedAt, String userId) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                    new JWTClaimsSet.Builder().subject(userId).claim("roles", List.of("CUSTOMER"))
                            .issueTime(Date.from(issuedAt))
                            .expirationTime(Date.from(issuedAt.plus(Duration.ofMinutes(10))))
                            .build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

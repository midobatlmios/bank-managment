package com.bank.management.ledger.fraud;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

/**
 * Task 5.7: the real fraud client against a fake fraud-service (WireMock), over real HTTP.
 *
 * <p>Each test sends its own transfer reference, and counts only the requests carrying it: a slow
 * answer from an earlier test may still reach WireMock's log after that test ended.
 */
class HttpFraudClientTest {
    private static final String PATH = "/internal/fraud/check";
    private static final String KEY = RealFraudClients.SERVICE_KEY;

    @RegisterExtension
    static final WireMockExtension FRAUD = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"))
            .build();

    private CircuitBreaker circuitBreaker;
    private FraudClient client;
    private String reference;

    @BeforeEach
    void createClient() {
        circuitBreaker = FraudClientConfiguration.newCircuitBreaker();
        // 5 s to answer, not the real 800 ms: most tests here are about what is sent or what an
        // answer does, and the first call to a fresh WireMock can take longer than 800 ms on a slow
        // machine (on battery, 2026-12-13: a correct ALLOW came back as "unavailable"). The one test
        // about the 800 ms limit builds its own client with it.
        client = client(FRAUD.baseUrl(), Duration.ofSeconds(5));
        reference = UUID.randomUUID().toString();
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @ParameterizedTest
    @EnumSource(FraudDecision.class)
    void readsEachDecision(FraudDecision decision) {
        fraudAnswers(okJson(answer(decision.name(), 55)));

        assertThat(client.check(request("2500.50")))
                .isEqualTo(new FraudCheckResponse(decision, 55, List.of("HIGH_AMOUNT")));
    }

    /** fraud-service lets in only the ledger, with its key (DESIGN §6.2), and needs every detail. */
    @Test
    void sendsTheTransferWithKeyAndCorrelationId() {
        fraudAnswers(okJson(answer("ALLOW", 0)));
        MDC.put(CorrelationIdFilter.HEADER_NAME, "correlation-7");

        client.check(request("2500.50"));

        FRAUD.verify(1, postRequestedFor(urlEqualTo(PATH))
                .withHeader("X-Service-Name", equalTo("ledger-service"))
                .withHeader("X-Service-Key", equalTo(KEY))
                .withHeader("X-Correlation-Id", equalTo("correlation-7"))
                .withRequestBody(matchingJsonPath("$.transferReference", equalTo(reference)))
                .withRequestBody(matchingJsonPath("$.userId", equalTo("15")))
                .withRequestBody(matchingJsonPath("$.fromAccountId", equalTo("101")))
                .withRequestBody(matchingJsonPath("$.toAccountId", equalTo("202")))
                // The amount as written, not through a double: fraud compares it to exact thresholds.
                .withRequestBody(containing("\"amount\":2500.50")));
    }

    /** Over 800 ms: the client hangs up and the fail policy decides, well before fraud would answer. */
    @Test
    void slowAnswerIsCutOffAfter800Milliseconds() {
        client = client(FRAUD.baseUrl(), Duration.ofMillis(800));
        fraudAnswers(okJson(answer("ALLOW", 0)).withFixedDelay(3_000));

        long start = System.nanoTime();
        assertUnavailable();
        Duration waited = Duration.ofNanos(System.nanoTime() - start);

        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(700)).isLessThan(Duration.ofMillis(1_500));
    }

    /** 401: our key is wrong. 400/409: our request is wrong. 5xx: fraud is broken. None is an answer. */
    @ParameterizedTest
    @ValueSource(ints = {400, 401, 409, 500, 503})
    void errorStatusIsUnavailableAndNotRetried(int status) {
        fraudAnswers(aResponse().withStatus(status));

        assertUnavailable();

        // No retry: the customer is waiting, and a held transfer is checked again later anyway.
        FRAUD.verify(1, postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.transferReference", equalTo(reference))));
    }

    @Test
    void brokenConnectionIsUnavailable() {
        fraudAnswers(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));

        assertUnavailable();
    }

    /** Nothing listening at all (fraud-service not started): refused at once, no 800 ms wait. */
    @Test
    void fraudServiceNotRunningIsUnavailableAtOnce() {
        client = client("http://127.0.0.1:1", Duration.ofMillis(800));

        long start = System.nanoTime();
        assertUnavailable();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(700));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "{}",
        "not json",
        "{\"decision\":\"MAYBE\",\"score\":55,\"triggeredRules\":[]}",
        "{\"decision\":\"ALLOW\",\"score\":101,\"triggeredRules\":[]}",
        "{\"decision\":\"ALLOW\",\"score\":-1,\"triggeredRules\":[]}",
        "{\"score\":10,\"triggeredRules\":[]}"})
    void unusableBodyIsUnavailable(String body) {
        fraudAnswers(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body));

        assertUnavailable();
    }

    @Test
    void openCircuitAnswersAtOnceWithoutCallingFraud() {
        fraudAnswers(aResponse().withStatus(500));
        for (int i = 0; i < 5; i++) {
            assertUnavailable();
        }
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertUnavailable();

        FRAUD.verify(5, postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.transferReference", equalTo(reference))));
    }

    @Test
    void circuitClosesAgainWhenFraudIsBack() {
        circuitBreaker.transitionToOpenState();
        // What the first call after 10 seconds does by itself.
        circuitBreaker.transitionToHalfOpenState();
        fraudAnswers(okJson(answer("ALLOW", 0)));

        client.check(request("10.00"));
        client.check(request("10.00"));

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void missingKeyStopsTheStartup() {
        FraudClientProperties properties = new FraudClientProperties(
                FRAUD.baseUrl(), "", Duration.ofMillis(200), Duration.ofMillis(800));

        assertThatThrownBy(() -> FraudClientConfiguration.create(RestClient.builder(), properties, circuitBreaker))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("service key");
    }

    @Test
    void keyIsNotPrinted() {
        assertThat(new FraudClientProperties("http://fraud", KEY, Duration.ZERO, Duration.ZERO).toString())
                .doesNotContain(KEY);
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> client.check(request("2500.50"))).isInstanceOf(FraudUnavailableException.class);
    }

    private FraudCheckRequest request(String amount) {
        return new FraudCheckRequest(reference, 15, 101, 202, new BigDecimal(amount));
    }

    private static String answer(String decision, int score) {
        return """
                {"decision":"%s","score":%d,"triggeredRules":["HIGH_AMOUNT"]}""".formatted(decision, score);
    }

    private static void fraudAnswers(ResponseDefinitionBuilder response) {
        FRAUD.stubFor(post(urlEqualTo(PATH)).willReturn(response));
    }

    /** 200 ms to connect, as in application.yml; the time to answer is the test's choice. */
    private FraudClient client(String baseUrl, Duration readTimeout) {
        return FraudClientConfiguration.create(
                RestClient.builder(),
                new FraudClientProperties(baseUrl, KEY, Duration.ofMillis(200), readTimeout),
                circuitBreaker);
    }
}

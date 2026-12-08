package com.bank.management.ledger.directory;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import com.bank.management.common.core.error.NotFoundException;
import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

/** Task 3.11: the real client against a fake auth-service (WireMock), over real HTTP. */
class HttpUserDirectoryClientTest {
    private static final String KEY = "k".repeat(32);
    private static final String PATH = "/internal/users/15/summary";
    private static final String VERIFIED = """
            {"id":15,"displayName":"Yassine A.","status":"ACTIVE","kycStatus":"VERIFIED"}""";

    @RegisterExtension
    static final WireMockExtension AUTH = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"))
            .build();

    private CircuitBreaker circuitBreaker;
    private UserDirectoryClient client;

    @BeforeEach
    void createClient() {
        circuitBreaker = AuthClientConfiguration.newCircuitBreaker();
        client = client(Duration.ofSeconds(5));
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void returnsTheSummaryAndSendsKeyAndCorrelationId() {
        authAnswers(okJson(VERIFIED));
        MDC.put(CorrelationIdFilter.HEADER_NAME, "correlation-1");

        assertThat(client.getSummary(15)).isEqualTo(new UserDirectorySummary(
                15, "Yassine A.", UserDirectoryStatus.ACTIVE, KycStatus.VERIFIED));

        AUTH.verify(1, getRequestedFor(urlEqualTo(PATH))
                .withHeader("X-Service-Name", equalTo("ledger-service"))
                .withHeader("X-Service-Key", equalTo(KEY))
                .withHeader("X-Correlation-Id", equalTo("correlation-1")));
    }

    /** For example from a scheduled job: no request, so no id to pass on. */
    @Test
    void worksWithoutACorrelationId() {
        authAnswers(okJson(VERIFIED));

        client.getSummary(15);

        AUTH.verify(getRequestedFor(urlEqualTo(PATH)).withHeader("X-Correlation-Id", absent()));
    }

    /** Every status auth-service can send must be known here, or the answer couldn't be read. */
    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "LOCKED", "DISABLED"})
    void understandsEveryUserStatus(String status) {
        authAnswers(okJson(VERIFIED.replace("ACTIVE", status)));

        assertThat(client.getSummary(15).status().name()).isEqualTo(status);
    }

    /**
     * User 99, not 15: we hang up, but WireMock is still busy with the request and may count it only
     * in the next test. With another URL it can't disturb a test that counts the calls for user 15.
     */
    @Test
    void slowAnswerIsCutOffAndBecomes503() {
        client = client(Duration.ofMillis(200));
        AUTH.stubFor(get(urlEqualTo("/internal/users/99/summary"))
                .willReturn(okJson(VERIFIED.replace("15", "99")).withFixedDelay(3_000)));

        long start = System.nanoTime();
        assertUnavailable(99);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_500));
    }

    /** 401: our key is wrong. 400: our request is wrong. The user can't fix either. */
    @ParameterizedTest
    @ValueSource(ints = {400, 401, 500, 503})
    void errorStatusBecomes503(int status) {
        authAnswers(aResponse().withStatus(status));

        assertUnavailable();
    }

    @Test
    void brokenConnectionBecomes503() {
        authAnswers(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));

        assertUnavailable();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{}",
        "not json",
        "{\"id\":16,\"displayName\":\"Other P.\",\"status\":\"ACTIVE\",\"kycStatus\":\"VERIFIED\"}",
        "{\"id\":15,\"displayName\":\"Yassine A.\",\"status\":\"ACTIVE\"}",
        "{\"id\":15,\"displayName\":\"Yassine A.\",\"status\":\"NEW_STATUS\",\"kycStatus\":\"VERIFIED\"}"})
    void unusableBodyBecomes503(String body) {
        authAnswers(okJson(body));

        assertUnavailable();
    }

    @Test
    void openCircuitAnswers503WithoutCallingAuth() {
        authAnswers(aResponse().withStatus(500));
        for (int i = 0; i < 5; i++) {
            assertUnavailable();
        }
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertUnavailable();

        AUTH.verify(5, getRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void circuitClosesAgainWhenAuthIsBack() {
        circuitBreaker.transitionToOpenState();
        // What the first call after 10 seconds does by itself.
        circuitBreaker.transitionToHalfOpenState();
        authAnswers(okJson(VERIFIED));

        client.getSummary(15);
        client.getSummary(15);

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    /** A staff typo in the user id must not block account opening for everybody else. */
    @Test
    void unknownUserIsNotFoundAndNeverOpensTheCircuit() {
        authAnswers(aResponse().withStatus(404));

        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> client.getSummary(15)).isInstanceOf(NotFoundException.class);
        }

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void missingKeyStopsTheStartup() {
        AuthClientProperties properties = new AuthClientProperties(
                AUTH.baseUrl(), "", Duration.ofSeconds(1), Duration.ofSeconds(1));

        assertThatThrownBy(() -> AuthClientConfiguration.create(RestClient.builder(), properties, circuitBreaker))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("service key");
    }

    @Test
    void keyIsNotPrinted() {
        assertThat(new AuthClientProperties("http://auth", KEY, Duration.ZERO, Duration.ZERO).toString())
                .doesNotContain(KEY);
    }

    private void assertUnavailable() {
        assertUnavailable(15);
    }

    private void assertUnavailable(long userId) {
        assertThatThrownBy(() -> client.getSummary(userId))
                .isInstanceOfSatisfying(BusinessException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private static void authAnswers(ResponseDefinitionBuilder response) {
        AUTH.stubFor(get(urlEqualTo(PATH)).willReturn(response));
    }

    private UserDirectoryClient client(Duration readTimeout) {
        return AuthClientConfiguration.create(
                RestClient.builder(),
                new AuthClientProperties(AUTH.baseUrl(), KEY, Duration.ofSeconds(2), readTimeout),
                circuitBreaker);
    }
}

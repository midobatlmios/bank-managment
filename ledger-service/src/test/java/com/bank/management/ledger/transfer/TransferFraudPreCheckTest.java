package com.bank.management.ledger.transfer;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.fraud.RealFraudClients;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.JsonNode;

/**
 * Task 5.7 "Done when": real transfers, through the real HTTP fraud client, against a fake
 * fraud-service (WireMock). {@code TransferFraudOutcomeTest} proves what each answer does with the
 * stub; this one proves the real client gets there: the answers it reads, and that a slow fraud-service
 * becomes "unavailable" after 800 ms, so the fail policy applies (DESIGN §8.5 step 5).
 */
class TransferFraudPreCheckTest extends TransferTestSupport {
    private static final String PATH = "/internal/fraud/check";
    /** Much longer than the 800 ms budget, so "cut off at 800 ms" and "waited for it" can't be confused. */
    private static final int SLOW_MS = 3_000;

    @RegisterExtension
    static final WireMockExtension FRAUD = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"))
            .build();

    @BeforeEach
    void useTheRealClient() {
        // Reset to the stub after each test by TransferTestSupport.
        // 5 s, not the real 800 ms: these tests are about what an answer does, and the first call
        // to a fresh WireMock can take longer than 800 ms on a slow machine (on battery it did, three
        // runs in a row on 2026-12-13: ALLOW came back as UNCHECKED). The two slow tests below put
        // the real 800 ms client back, because the limit is what they test.
        fraudClient.forwardTo(RealFraudClients.pointingAt(FRAUD.baseUrl(), Duration.ofSeconds(5)));
        deposit(alice, "3000.00");
    }

    @Test
    void allowSendsTheMoney() throws Exception {
        fraudAnswers(okJson(answer("ALLOW", 30)));

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "500.00")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED")));

        String reference = body.get("reference").asText();
        Map<String, Object> row = transferRow(reference);
        assertEquals("ALLOW", row.get("fraud_decision"));
        assertEquals(30, ((Number) row.get("fraud_score")).intValue());
        assertBalance(bob, "500.00");
        // Fraud was asked about this very transfer, by its reference, with the ledger's account ids.
        FRAUD.verify(1, postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(matchingJsonPath("$.transferReference", equalTo(reference)))
                .withRequestBody(matchingJsonPath("$.userId", equalTo(String.valueOf(aliceId))))
                .withRequestBody(matchingJsonPath("$.fromAccountId", equalTo(String.valueOf(alice.getId()))))
                .withRequestBody(matchingJsonPath("$.toAccountId", equalTo(String.valueOf(bob.getId())))));
    }

    @Test
    void reviewHoldsTheTransfer() throws Exception {
        fraudAnswers(okJson(answer("REVIEW", 70)));

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "500.00")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ON_HOLD"))
                .andExpect(jsonPath("$.holdReason").value("FRAUD_REVIEW")));

        Map<String, Object> row = transferRow(body.get("reference").asText());
        assertEquals("REVIEW", row.get("fraud_decision"));
        assertEquals(70, ((Number) row.get("fraud_score")).intValue());
        assertBalance(bob, "0.00");
    }

    @Test
    void blockRejectsTheTransfer() throws Exception {
        fraudAnswers(okJson(answer("BLOCK", 90)));

        transfer(aliceId, key(), alice, bob, "500.00")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRANSFER_REJECTED"));

        Map<String, Object> row = latestTransferFrom(alice);
        assertEquals("REJECTED", row.get("status"));
        assertEquals("BLOCK", row.get("fraud_decision"));
        assertBalance(alice, "3000.00");
    }

    /** Fraud too slow, amount under 2,000: the money goes, marked UNCHECKED, without waiting 3 s. */
    @Test
    void slowFraudAndSmallAmountGoesAheadUnchecked() throws Exception {
        fraudClient.forwardTo(RealFraudClients.pointingAt(FRAUD.baseUrl()));
        fraudAnswers(okJson(answer("BLOCK", 100)).withFixedDelay(SLOW_MS));

        long start = System.nanoTime();
        JsonNode body = read(transfer(aliceId, key(), alice, bob, "1999.99")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED")));
        Duration waited = Duration.ofNanos(System.nanoTime() - start);

        Map<String, Object> row = transferRow(body.get("reference").asText());
        assertEquals("UNCHECKED", row.get("fraud_decision"));
        assertNull(row.get("fraud_score"));
        assertBalance(bob, "1999.99");
        // The late BLOCK never counted: the client had hung up at 800 ms.
        assertThat(waited).isLessThan(Duration.ofMillis(SLOW_MS - 1_000));
    }

    /** Fraud too slow, amount of 2,000 or more: the transfer waits ON_HOLD, no money moves. */
    @Test
    void slowFraudAndBigAmountIsHeld() throws Exception {
        fraudClient.forwardTo(RealFraudClients.pointingAt(FRAUD.baseUrl()));
        fraudAnswers(okJson(answer("ALLOW", 0)).withFixedDelay(SLOW_MS));

        JsonNode body = read(transfer(aliceId, key(), alice, bob, "2000.00")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ON_HOLD"))
                .andExpect(jsonPath("$.holdReason").value("FRAUD_UNAVAILABLE")));

        Map<String, Object> row = transferRow(body.get("reference").asText());
        assertEquals("UNCHECKED", row.get("fraud_decision"));
        assertBalance(alice, "3000.00");
        assertBalance(bob, "0.00");
    }

    private static String answer(String decision, int score) {
        return """
                {"decision":"%s","score":%d,"triggeredRules":[]}""".formatted(decision, score);
    }

    private static void fraudAnswers(ResponseDefinitionBuilder response) {
        FRAUD.stubFor(post(urlEqualTo(PATH)).willReturn(response));
    }
}

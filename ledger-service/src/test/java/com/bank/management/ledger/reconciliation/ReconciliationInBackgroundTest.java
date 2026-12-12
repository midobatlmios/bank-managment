package com.bank.management.ledger.reconciliation;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 6.11 (DESIGN §8.7): {@code POST /api/admin/reconciliation/run} answers 202 at once and the checks
 * run in the background; {@code GET /runs/{id}} gives the result; one run at a time.
 *
 * <p>To look at a run while it is RUNNING, a spy holds the checks on the background thread (named
 * "reconciliation") until the test opens the gate. The after-each reconciliation of the test listener
 * runs on the main thread, so it is never held.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReconciliationInBackgroundTest {
    private static final long ADMIN_ID = 301;

    @MockitoSpyBean
    private ReconciliationChecks checks;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    /** While set, the background checks wait for it. */
    private final AtomicReference<CountDownLatch> gate = new AtomicReference<>();

    /** While set, the background checks throw it instead of checking. */
    private final AtomicReference<RuntimeException> failure = new AtomicReference<>();

    @BeforeEach
    void holdTheBackgroundChecks() {
        doAnswer(invocation -> {
            if (Thread.currentThread().getName().equals("reconciliation")) {
                CountDownLatch waitFor = gate.get();
                if (waitFor != null && !waitFor.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the test never opened the gate");
                }
                RuntimeException thrown = failure.get();
                if (thrown != null) {
                    throw thrown;
                }
            }
            return invocation.callRealMethod();
        }).when(checks).check();
    }

    @AfterEach
    void openTheGate() {
        CountDownLatch waitFor = gate.getAndSet(null);
        if (waitFor != null) {
            waitFor.countDown();
        }
        failure.set(null);
    }

    @Test
    void thePostAnswersAtOnceAndTheResultIsReadById() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        gate.set(held);

        JsonNode started = start();
        assertThat(started.get("status").asString()).isEqualTo("RUNNING");
        long runId = started.get("id").asLong();
        assertThat(byId(runId).get("status").asString()).isEqualTo("RUNNING");

        held.countDown();
        assertThat(waitUntilDone(runId).get("status").asString()).isEqualTo("OK");
    }

    @Test
    void aSecondPostDuringARunGetsThatRunInsteadOfAnotherScan() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        gate.set(held);

        long first = start().get("id").asLong();
        long second = start().get("id").asLong();

        assertThat(second).isEqualTo(first);
        held.countDown();
        waitUntilDone(first);
        // Once it is over, a POST starts a new run.
        long third = start().get("id").asLong();
        assertThat(third).isGreaterThan(first);
        waitUntilDone(third);
    }

    @Test
    void aFailingRunEndsAsErrorAndTheNextOneCanStart() throws Exception {
        failure.set(new IllegalStateException("database went away"));

        long failed = start().get("id").asLong();
        JsonNode result = waitUntilDone(failed);

        assertThat(result.get("status").asString()).isEqualTo("ERROR");
        assertThat(result.toString()).contains("database went away");
        failure.set(null);
        assertThat(waitUntilDone(start().get("id").asLong()).get("status").asString()).isEqualTo("OK");
    }

    @Test
    void anUnknownRunIs404() throws Exception {
        mockMvc.perform(get("/api/admin/reconciliation/runs/999999999").with(asAdmin(ADMIN_ID)))
                .andExpect(status().isNotFound());
    }

    private JsonNode start() throws Exception {
        return objectMapper.readTree(mockMvc.perform(post("/api/admin/reconciliation/run").with(asAdmin(ADMIN_ID)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode byId(long runId) throws Exception {
        return objectMapper.readTree(mockMvc.perform(
                        get("/api/admin/reconciliation/runs/" + runId).with(asAdmin(ADMIN_ID)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode waitUntilDone(long runId) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            JsonNode run = byId(runId);
            if (!"RUNNING".equals(run.get("status").asString())) {
                return run;
            }
            assertThat(System.nanoTime()).as("run %d still RUNNING after 30 s", runId).isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}

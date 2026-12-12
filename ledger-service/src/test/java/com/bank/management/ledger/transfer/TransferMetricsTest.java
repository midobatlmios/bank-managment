package com.bank.management.ledger.transfer;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.fraud.FraudDecision;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Task 6.1: the DESIGN §14 metrics move when transfers run. The registry is shared by every test of
 * the same Spring context, so each check compares "after" with "before", never an absolute number.
 */
class TransferMetricsTest extends TransferTestSupport {
    @Autowired
    private MeterRegistry registry;

    @Test
    void aCompletedTransferIsCountedTimedAndItsLocksAndFraudCheckMeasured() throws Exception {
        deposit(alice, "500.00");
        double completed = transfers("COMPLETED");
        long timed = timerCount("transfer.duration", "status", "COMPLETED");
        long fraudChecks = timerCount("fraud.check.duration", "decision", "ALLOW");
        long transferLocks = timerCount("lock.wait", "where", "transfer");
        long postingLocks = timerCount("lock.wait", "where", "posting");

        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isCreated());

        assertThat(transfers("COMPLETED")).isEqualTo(completed + 1);
        assertThat(timerCount("transfer.duration", "status", "COMPLETED")).isEqualTo(timed + 1);
        assertThat(timerCount("fraud.check.duration", "decision", "ALLOW")).isEqualTo(fraudChecks + 1);
        assertThat(timerCount("lock.wait", "where", "transfer")).isEqualTo(transferLocks + 1);
        // Default mode (task 6.7.2): the transfer's lock is tagged pessimistic.
        assertThat(registry.find("lock.wait").tag("where", "transfer").tag("mode", "pessimistic").timer())
                .isNotNull();
        // PostingService locks again (already held, so it doesn't wait): one more sample.
        assertThat(timerCount("lock.wait", "where", "posting")).isEqualTo(postingLocks + 1);
    }

    @Test
    void aRetryWithTheSameKeyIsNotCountedAgain() throws Exception {
        deposit(alice, "500.00");
        String key = key();
        transfer(aliceId, key, alice, bob, "100.00").andExpect(status().isCreated());
        double completed = transfers("COMPLETED");

        transfer(aliceId, key, alice, bob, "100.00").andExpect(status().isCreated());

        assertThat(transfers("COMPLETED")).isEqualTo(completed);
    }

    @Test
    void withFraudDownSmallTransfersAreCountedAsSentAndBigOnesAsHeld() throws Exception {
        deposit(alice, "5000.00");
        fraudClient.setUnavailable();
        double sent = fallbacks("sent");
        double held = fallbacks("held");
        double onHold = transfers("ON_HOLD");
        long unchecked = timerCount("fraud.check.duration", "decision", "UNCHECKED");

        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isCreated());
        transfer(aliceId, key(), alice, bob, "2000.00").andExpect(status().isAccepted());

        assertThat(fallbacks("sent")).isEqualTo(sent + 1);
        assertThat(fallbacks("held")).isEqualTo(held + 1);
        assertThat(transfers("ON_HOLD")).isEqualTo(onHold + 1);
        assertThat(timerCount("fraud.check.duration", "decision", "UNCHECKED")).isEqualTo(unchecked + 2);
    }

    @Test
    void rejectedAndFailedTransfersAreCountedToo() throws Exception {
        double rejected = transfers("REJECTED");
        double failed = transfers("FAILED");

        // Balance 0, overdraft 1,000: 1,500 would end at -1,500. INSUFFICIENT_FUNDS, saved as FAILED.
        transfer(aliceId, key(), alice, bob, "1500.00").andExpect(status().isUnprocessableContent());
        fraudClient.setDecision(FraudDecision.BLOCK);
        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isUnprocessableContent());

        assertThat(transfers("FAILED")).isEqualTo(failed + 1);
        assertThat(transfers("REJECTED")).isEqualTo(rejected + 1);
    }

    @Test
    void theAdminReadsTheMetricsOverHttpAndACustomerCannot() throws Exception {
        deposit(alice, "500.00");
        transfer(aliceId, key(), alice, bob, "100.00").andExpect(status().isCreated());

        mockMvc.perform(get("/actuator/metrics/transfers").param("tag", "status:COMPLETED").with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.measurements[0].statistic").value("COUNT"));
        // p95 for the results table (§14), and the connection pool's own metrics from Boot.
        mockMvc.perform(get("/actuator/metrics/transfer.duration.percentile")
                        .param("tag", "phi:0.95").with(asAdmin(1)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/actuator/metrics/hikaricp.connections.active").with(asAdmin(1)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/metrics/transfers").with(asCustomer(aliceId)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/metrics/transfers"))
                .andExpect(status().isUnauthorized());
    }

    private double transfers(String status) {
        Counter counter = registry.find("transfers").tag("status", status).counter();
        return counter == null ? 0 : counter.count();
    }

    private double fallbacks(String action) {
        Counter counter = registry.find("fraud.fallback").tag("action", action).counter();
        return counter == null ? 0 : counter.count();
    }

    private long timerCount(String name, String tag, String value) {
        Timer timer = registry.find(name).tag(tag, value).timer();
        return timer == null ? 0 : timer.count();
    }
}

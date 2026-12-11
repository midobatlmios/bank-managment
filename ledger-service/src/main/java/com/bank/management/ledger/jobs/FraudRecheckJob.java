package com.bank.management.ledger.jobs;

import com.bank.management.ledger.fraud.FraudCheckRequest;
import com.bank.management.ledger.fraud.FraudClient;
import com.bank.management.ledger.fraud.FraudCheckResponse;
import com.bank.management.ledger.fraud.FraudUnavailableException;
import com.bank.management.ledger.transfer.FraudOutcome;
import com.bank.management.ledger.transfer.HeldTransfers;
import com.bank.management.ledger.transfer.RecheckOutcome;
import com.bank.management.ledger.transfer.Transfer;
import com.bank.management.ledger.transfer.TransferRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * DESIGN §8.6 "Fraud recheck" (task 5.9): every minute, ask fraud-service again about the holds made
 * while it was down ({@code FRAUD_UNAVAILABLE}), and act on the answer (§8.5 "Held transfers").
 *
 * <p>The call goes out with the <b>same</b> reference and details as the first one. fraud-service keeps
 * one check per transfer, so if the first answer only came too late, it gives that same answer back
 * and makes no second alert.
 *
 * <p>Each call is made with no transaction open (no lock is held while waiting on the network, as in
 * step 5). Each answer is then applied in its own transaction, which locks the row and checks it again.
 * So a hold the customer cancels at the same moment is never overwritten, and a second run (or a second
 * instance) finds nothing left to do.
 *
 * <p>Still unavailable → the run stops at once: while fraud-service is down, each further call would
 * only wait for its timeout. The next run tries again; a hold that is never checked expires after 48 h.
 */
@Component
public class FraudRecheckJob {
    /** Oldest first, at most this many per run: 50 answers of ~100 ms fit easily in a minute. */
    static final int BATCH_SIZE = 50;

    private final TransferRepository transferRepository;
    private final FraudClient fraudClient;
    private final HeldTransfers heldTransfers;
    private final Clock clock;

    public FraudRecheckJob(
            TransferRepository transferRepository,
            FraudClient fraudClient,
            HeldTransfers heldTransfers,
            Clock clock) {
        this.transferRepository = transferRepository;
        this.fraudClient = fraudClient;
        this.heldTransfers = heldTransfers;
        this.clock = clock;
    }

    public Result run() {
        List<Transfer> holds = transferRepository.findUnavailableHolds(
                Instant.now(clock), PageRequest.of(0, BATCH_SIZE));
        Map<RecheckOutcome, Integer> counts = new EnumMap<>(RecheckOutcome.class);
        for (Transfer hold : holds) {
            FraudCheckResponse answer;
            try {
                answer = fraudClient.check(new FraudCheckRequest(
                        hold.getReference(),
                        hold.getUserId(),
                        hold.getFromAccountId(),
                        hold.getToAccountId(),
                        hold.getAmount()));
            } catch (FraudUnavailableException stillDown) {
                return new Result(counts, true);
            }
            RecheckOutcome outcome = heldTransfers.applyRecheck(hold.getId(), FraudOutcome.of(answer));
            counts.merge(outcome, 1, Integer::sum);
        }
        return new Result(counts, false);
    }

    /**
     * @param outcomes         how many holds ended each way in this run
     * @param fraudStillDown   true if the run stopped because fraud-service still didn't answer
     */
    public record Result(Map<RecheckOutcome, Integer> outcomes, boolean fraudStillDown) {
        public Result {
            outcomes = Map.copyOf(outcomes);
        }

        public int count(RecheckOutcome outcome) {
            return outcomes.getOrDefault(outcome, 0);
        }

        public int total() {
            return outcomes.values().stream().mapToInt(Integer::intValue).sum();
        }
    }
}

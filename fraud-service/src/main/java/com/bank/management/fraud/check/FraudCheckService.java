package com.bank.management.fraud.check;

import com.bank.management.common.core.error.ConflictException;
import com.bank.management.fraud.alert.FraudAlerts;
import com.bank.management.fraud.check.CheckRequests.Stored;
import com.bank.management.fraud.rule.FraudRuleEngine;
import com.bank.management.fraud.rule.RiskAssessment;
import com.bank.management.fraud.rule.RiskAssessment.Decision;
import com.bank.management.fraud.rule.TransferCheck;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The pre-check (DESIGN §9): score the transfer, save the question and the answer, and raise an alert
 * for REVIEW and BLOCK.
 *
 * <p><b>Asked once per transfer.</b> A transfer already checked gets its first answer back: nothing is
 * scored, saved or raised again (see V3). Two copies arriving together both try to insert; the unique
 * key lets one win, and the other rolls back and returns the winner's answer.
 *
 * <p><b>Short transaction.</b> The rules read first (a few indexed queries), then three inserts. No
 * call to another service happens inside it: the whole check must answer in under 300 ms.
 */
@Service
public class FraudCheckService {
    private static final Logger log = LoggerFactory.getLogger(FraudCheckService.class);

    private final FraudRuleEngine engine;
    private final CheckRequests checkRequests;
    private final FraudAlerts fraudAlerts;
    private final TransactionTemplate transaction;
    private final Clock clock;

    FraudCheckService(
            FraudRuleEngine engine,
            CheckRequests checkRequests,
            FraudAlerts fraudAlerts,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.engine = engine;
        this.checkRequests = checkRequests;
        this.fraudAlerts = fraudAlerts;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    public FraudCheckResponse check(FraudCheckRequest request) {
        Optional<FraudCheckResponse> earlier = earlierAnswer(request);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        try {
            return transaction.execute(status -> checkNow(request));
        } catch (DuplicateKeyException exception) {
            // Another copy of the same question was saved first: its answer is the answer.
            return earlierAnswer(request).orElseThrow(() -> exception);
        }
    }

    private FraudCheckResponse checkNow(FraudCheckRequest request) {
        Instant now = clock.instant();
        TransferCheck check = request.toTransferCheck();
        RiskAssessment assessment = engine.assess(check, now);

        checkRequests.insert(request, assessment, now);
        if (assessment.decision() != Decision.ALLOW) {
            long alertId = fraudAlerts.raise(check, assessment, now);
            log.info("Fraud alert {} for transfer {}: {} {} (score {}, rules {})", alertId,
                    request.transferReference(), assessment.decision(), assessment.severity(),
                    assessment.score(), assessment.triggeredRules());
        }
        return new FraudCheckResponse(assessment.decision(), assessment.score(), assessment.triggeredRules());
    }

    /**
     * The answer already given for this transfer, if any. The same reference with other details is a
     * bug on the caller's side: 409, rather than an answer about a different transfer.
     */
    private Optional<FraudCheckResponse> earlierAnswer(FraudCheckRequest request) {
        Optional<Stored> stored = checkRequests.find(request.transferReference());
        if (stored.isPresent() && !stored.get().sameTransfer(request)) {
            throw new ConflictException("Transfer " + request.transferReference()
                    + " was already checked with different details");
        }
        return stored.map(Stored::answer);
    }
}

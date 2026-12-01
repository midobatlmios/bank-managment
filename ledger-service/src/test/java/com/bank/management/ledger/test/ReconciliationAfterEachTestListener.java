package com.bank.management.ledger.test;

import com.bank.management.ledger.reconciliation.ReconciliationChecks;
import com.bank.management.ledger.reconciliation.ReconciliationReport;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Concurrency/integration test 6 (DESIGN §13): after <b>every</b> Spring test method, the books
 * must still balance. It runs the three reconciliation checks (without saving a run row) and
 * fails the test if any of them finds a problem.
 *
 * <p>Why after every test: a test can pass its own assertions and still leave the ledger
 * broken (a balance changed outside PostingService, an unbalanced entry). This catches that in
 * the test that did it, not weeks later.
 *
 * <p><b>Order.</b> Spring calls the "after" callbacks in reverse order, so a <i>low</i> order
 * number runs <i>last</i>. Spring's transaction listener (order 4000) rolls back
 * {@code @Transactional} tests in its afterTestMethod; with a lower number, this check runs
 * after that rollback and looks at what really stayed in the database.
 *
 * <p>A test that corrupts the ledger on purpose must undo it before it ends.
 */
public class ReconciliationAfterEachTestListener implements TestExecutionListener, Ordered {

    @Override
    public void afterTestMethod(TestContext testContext) {
        if (!testContext.hasApplicationContext()) {
            return;
        }
        ReconciliationChecks checks = testContext.getApplicationContext()
                .getBeanProvider(ReconciliationChecks.class)
                .getIfAvailable();
        if (checks == null) {
            return; // A test slice without the database: nothing to check.
        }
        ReconciliationReport report = checks.check();
        if (!report.ok()) {
            throw new AssertionError("Reconciliation found " + report.mismatchCount()
                    + " problem(s) after " + testContext.getTestMethod().getName() + ": " + report);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }
}

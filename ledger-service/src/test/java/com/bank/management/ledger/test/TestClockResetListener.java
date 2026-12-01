package com.bank.management.ledger.test;

import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * After every Spring test method: put the {@link TestClock} back to the real time. A test that
 * pins the clock and fails before its own cleanup can't leave the next test living in 2030.
 *
 * <p>Order: runs before the reconciliation check (a lower number runs later in "after"
 * callbacks), which doesn't care about the time anyway.
 */
public class TestClockResetListener implements TestExecutionListener, Ordered {

    @Override
    public void afterTestMethod(TestContext testContext) {
        if (!testContext.hasApplicationContext()) {
            return;
        }
        TestClock clock = testContext.getApplicationContext().getBeanProvider(TestClock.class).getIfAvailable();
        if (clock != null) {
            clock.reset();
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}

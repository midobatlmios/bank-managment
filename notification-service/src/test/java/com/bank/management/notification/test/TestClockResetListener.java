package com.bank.management.notification.test;

import com.bank.management.notification.email.EmailDeliveryJob;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * After every Spring test method: put the {@link TestClock} back to the real time, empty the
 * {@link FakeEmailSender} and the {@link TestSleeper}, and lift the email job's pause. A test that fails before its own cleanup can't leave the next test
 * living in 2030, or with a sender that still refuses every email.
 */
public class TestClockResetListener implements TestExecutionListener, Ordered {

    @Override
    public void afterTestMethod(TestContext testContext) {
        if (!testContext.hasApplicationContext()) {
            return;
        }
        var context = testContext.getApplicationContext();
        TestClock clock = context.getBeanProvider(TestClock.class).getIfAvailable();
        if (clock != null) {
            clock.reset();
        }
        FakeEmailSender sender = context.getBeanProvider(FakeEmailSender.class).getIfAvailable();
        if (sender != null) {
            sender.reset();
        }
        TestSleeper sleeper = context.getBeanProvider(TestSleeper.class).getIfAvailable();
        if (sleeper != null) {
            sleeper.reset();
        }
        // A "server down" pause set at a pinned time must not silence the next test's email job.
        EmailDeliveryJob emailJob = context.getBeanProvider(EmailDeliveryJob.class).getIfAvailable();
        if (emailJob != null) {
            emailJob.resumeNow();
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}

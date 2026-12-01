package com.bank.management.ledger.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.ledger.test.ConcurrentRunner.Outcome;
import com.bank.management.ledger.test.ConcurrentRunner.Results;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

/** The helper's own tests (task 2.4). No Spring, no database: plain threads. */
class ConcurrentRunnerTest {

    /**
     * The proof that tasks run <i>together</i>: a CyclicBarrier for 50 only opens when 50 threads
     * are waiting at it at the same time. If the runner started tasks one after another (or had
     * fewer threads than tasks), the barrier would never fill up and every task would fail.
     * Repeated 10 times: "Done when" asks for 10 passes in a row.
     */
    @RepeatedTest(10)
    void allTasksAreRunningAtTheSameTime() {
        int count = 50;
        CyclicBarrier everyoneHere = new CyclicBarrier(count);

        Results<Integer> results = ConcurrentRunner.run(count, index -> {
            everyoneHere.await(10, TimeUnit.SECONDS);
            return index;
        });

        assertEquals(count, results.successCount(), () -> "errors: " + results.errors());
        assertEquals(IntStream.range(0, count).boxed().toList(), results.values(), "values come back in task order");
    }

    /** The classic shared counter: 100 threads × 1,000 increments, none may be lost. */
    @RepeatedTest(10)
    void atomicCounterSeesEveryIncrement() {
        AtomicInteger counter = new AtomicInteger();

        Results<Void> results = ConcurrentRunner.run(100, index -> {
            for (int i = 0; i < 1_000; i++) {
                counter.incrementAndGet();
            }
            return null;
        });

        assertEquals(100, results.successCount());
        assertEquals(100_000, counter.get());
    }

    /** A failing task doesn't stop the others, and its own exception is kept (not a wrapper). */
    @Test
    void exceptionsAreCollectedPerTask() {
        Results<Integer> results = ConcurrentRunner.run(10, index -> {
            if (index % 2 == 1) {
                throw new IllegalStateException("odd " + index);
            }
            return index;
        });

        assertEquals(List.of(0, 2, 4, 6, 8), results.values());
        assertEquals(5, results.errorCount());
        Throwable first = results.errors().get(0);
        assertInstanceOf(IllegalStateException.class, first);
        assertEquals("odd 1", first.getMessage());
        Map<String, Long> counts = results.countBy(outcome -> outcome.succeeded() ? "ok" : "failed");
        assertEquals(Map.of("ok", 5L, "failed", 5L), counts);
        Outcome<Integer> third = results.outcomes().get(3);
        assertEquals(3, third.index());
        assertTrue(!third.succeeded());
    }

    /** A stuck task fails the test quickly, says which task, and gets interrupted (no leaked thread). */
    @Test
    void stuckTaskFailsWithItsNumberAndStackAndIsInterrupted() throws Exception {
        CountDownLatch neverOpened = new CountDownLatch(1);
        CountDownLatch stuckTaskWasInterrupted = new CountDownLatch(1);

        AssertionError error = assertThrows(AssertionError.class,
                () -> ConcurrentRunner.run(3, Duration.ofSeconds(1), index -> {
                    if (index == 2) {
                        try {
                            neverOpened.await();
                        } catch (InterruptedException interrupted) {
                            stuckTaskWasInterrupted.countDown();
                            throw interrupted;
                        }
                    }
                    return index;
                }));

        assertTrue(error.getMessage().contains("1 of 3 tasks did not finish"), error.getMessage());
        assertTrue(error.getMessage().contains("Tasks [2]"), error.getMessage());
        assertTrue(error.getMessage().contains("Task 2 is waiting here"), error.getMessage());
        assertTrue(stuckTaskWasInterrupted.await(5, TimeUnit.SECONDS), "the stuck thread must be stopped");
    }

    @Test
    void needsAtLeastOneTask() {
        assertThrows(IllegalArgumentException.class, () -> ConcurrentRunner.run(0, index -> index));
    }
}

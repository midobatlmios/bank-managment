package com.bank.management.ledger.test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Runs N tasks at the same moment and collects what each one returned or threw (DESIGN §13).
 *
 * <pre>
 * Results&lt;Integer&gt; results = ConcurrentRunner.run(100, i -&gt; transfer(alice, bob, "10.00"));
 * assertEquals(50, results.countBy(Outcome::value).get(201));
 * </pre>
 *
 * <p><b>Why a start gate.</b> If we just submitted 100 tasks, the first ones would often finish
 * before the last ones even start, and the "race" would really be one-after-the-other. So every
 * task first says "I'm ready" ({@code ready} latch), then waits at the gate ({@code start}
 * latch). Only when all N are waiting does the gate open, and they all run at once.
 *
 * <p><b>Why one thread per task.</b> With fewer threads than tasks, some tasks could not reach
 * the gate until others finished, and the gate would wait forever. So the pool has N threads.
 *
 * <p><b>Why a timeout.</b> A deadlock or a lock wait that never ends would hang the build. The
 * runner waits at most {@code timeout}, then fails and prints where the stuck tasks are waiting.
 *
 * <p><b>Database note.</b> Tasks that use the database also queue for a connection: HikariCP
 * has 10 by default, so at most 10 of them hit MySQL at the very same time. That is still a
 * real race (and it is how production behaves too).
 */
public final class ConcurrentRunner {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);
    private static final String THREAD_PREFIX = "concurrent-task-";

    private ConcurrentRunner() {
    }

    /** A task that knows its number (0 … N-1), so tasks can do slightly different things. */
    @FunctionalInterface
    public interface Task<T> {
        T call(int index) throws Exception;
    }

    /** What one task did: either a value or an error, never both. */
    public record Outcome<T>(int index, T value, Throwable error) {
        public boolean succeeded() {
            return error == null;
        }
    }

    /** All outcomes, in task order (index 0 first), whatever order the tasks finished in. */
    public record Results<T>(List<Outcome<T>> outcomes) {
        public Results {
            outcomes = List.copyOf(outcomes);
        }

        public List<T> values() {
            return outcomes.stream().filter(Outcome::succeeded).map(Outcome::value).toList();
        }

        public List<Throwable> errors() {
            return outcomes.stream().filter(outcome -> !outcome.succeeded()).map(Outcome::error).toList();
        }

        public int successCount() {
            return values().size();
        }

        public int errorCount() {
            return errors().size();
        }

        /**
         * Groups the outcomes and counts each group, e.g. by HTTP status or by error code:
         * {@code countBy(o -> o.succeeded() ? "OK" : o.error().getClass().getSimpleName())}.
         */
        public <K> Map<K, Long> countBy(Function<Outcome<T>, K> key) {
            return outcomes.stream().collect(Collectors.groupingBy(key, LinkedHashMap::new, Collectors.counting()));
        }
    }

    public static <T> Results<T> run(int count, Task<T> task) {
        return run(count, DEFAULT_TIMEOUT, task);
    }

    public static <T> Results<T> run(int count, Duration timeout, Task<T> task) {
        if (count < 1) {
            throw new IllegalArgumentException("count must be at least 1");
        }
        Objects.requireNonNull(timeout, "timeout");
        Objects.requireNonNull(task, "task");

        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>(count);
        try {
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    // A name per task, so a stuck one can be found in the timeout message.
                    Thread.currentThread().setName(THREAD_PREFIX + index);
                    ready.countDown();
                    start.await();
                    return task.call(index);
                }));
            }

            if (!ready.await(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new AssertionError("Only " + (count - ready.getCount()) + " of " + count
                        + " threads were ready to start after " + timeout);
            }
            long deadline = System.nanoTime() + timeout.toNanos();
            start.countDown(); // Go!

            List<Outcome<T>> outcomes = new ArrayList<>(count);
            List<Integer> unfinished = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                long remaining = Math.max(0, deadline - System.nanoTime());
                try {
                    outcomes.add(new Outcome<>(i, futures.get(i).get(remaining, TimeUnit.NANOSECONDS), null));
                } catch (ExecutionException exception) {
                    // The task threw: keep what it threw (not Java's wrapper around it).
                    outcomes.add(new Outcome<>(i, null, exception.getCause()));
                } catch (TimeoutException exception) {
                    unfinished.add(i);
                }
            }
            if (!unfinished.isEmpty()) {
                throw new AssertionError(unfinished.size() + " of " + count + " tasks did not finish within "
                        + timeout + " (a deadlock or a lock that is never released?). Tasks " + unfinished
                        + stackOfFirstStuckTask(unfinished.get(0)));
            }
            return new Results<>(outcomes);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running concurrent tasks", exception);
        } finally {
            // Also frees threads still waiting at the gate if something above failed.
            pool.shutdownNow();
        }
    }

    private static String stackOfFirstStuckTask(int index) {
        return Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> entry.getKey().getName().equals(THREAD_PREFIX + index))
                .findFirst()
                .map(entry -> "\nTask " + index + " is waiting here:\n\tat " + String.join("\n\tat ",
                        Arrays.stream(entry.getValue()).limit(15).map(StackTraceElement::toString).toList()))
                .orElse("");
    }
}

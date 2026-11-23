package com.bank.management.ledger.idempotency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class IdempotencyServiceTest {
    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void storedResponseCanBeFoundAndDifferentRequestIsRejected() {
        String scope = testScope();
        String key = "test-" + UUID.randomUUID();
        String requestHash = idempotencyService.hashRequest(Map.of("amount", "10.00"));
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        try {
            IdempotencyRecord saved = transaction.execute(status -> idempotencyService.store(
                    scope,
                    key,
                    requestHash,
                    201,
                    Map.of("reference", "transfer-123")));
            assertEquals(201, saved.responseStatus());
            assertEquals(
                    "transfer-123",
                    idempotencyService.find(scope, key, requestHash)
                            .orElseThrow()
                            .responseBody()
                            .get("reference")
                            .asText());
            assertEquals(7, saved.expiresAt().getEpochSecond() / 86400
                    - saved.createdAt().getEpochSecond() / 86400);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> idempotencyService.find(
                            scope,
                            key,
                            idempotencyService.hashRequest(Map.of("amount", "11.00"))));
            assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, exception.getErrorCode());

            BusinessException storeException = assertThrows(
                    BusinessException.class,
                    () -> transaction.execute(status -> idempotencyService.store(
                            scope,
                            key,
                            idempotencyService.hashRequest(Map.of("amount", "11.00")),
                            201,
                            Map.of("reference", "different-transfer"))));
            assertEquals(ErrorCode.IDEMPOTENCY_KEY_REUSED, storeException.getErrorCode());
        } finally {
            jdbcTemplate.update(
                    "DELETE FROM idempotency_records WHERE scope = ? AND idem_key = ?",
                    scope,
                    key);
        }
    }

    @Test
    void concurrentStoreReturnsWinnerAndRollsBackLosingTransaction() throws Exception {
        String scope = testScope();
        String key = "race-" + UUID.randomUUID();
        String requestHash = idempotencyService.hashRequest(Map.of("amount", "42.00"));
        CountDownLatch bothReadMissing = new CountDownLatch(2);
        CountDownLatch allowStore = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<IdempotencyRecord> first = executor.submit(() -> attemptConcurrentStore(
                scope, key, requestHash, bothReadMissing, allowStore));
        Future<IdempotencyRecord> second = executor.submit(() -> attemptConcurrentStore(
                scope, key, requestHash, bothReadMissing, allowStore));

        try {
            assertTrue(bothReadMissing.await(15, TimeUnit.SECONDS));
            allowStore.countDown();
            IdempotencyRecord firstResult = first.get(30, TimeUnit.SECONDS);
            IdempotencyRecord secondResult = second.get(30, TimeUnit.SECONDS);

            assertEquals(201, firstResult.responseStatus());
            assertEquals(firstResult.responseBody(), secondResult.responseBody());
            assertEquals(1, jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM audit_log
                    WHERE action = 'IDEMPOTENCY_RACE_TEST' AND target_id = ?
                    """,
                    Integer.class,
                    scope));
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM idempotency_records WHERE scope = ? AND idem_key = ?",
                    Integer.class,
                    scope,
                    key));
        } finally {
            allowStore.countDown();
            executor.shutdownNow();
            jdbcTemplate.update(
                    "DELETE FROM audit_log WHERE action = 'IDEMPOTENCY_RACE_TEST' AND target_id = ?",
                    scope);
            jdbcTemplate.update(
                    "DELETE FROM idempotency_records WHERE scope = ? AND idem_key = ?",
                    scope,
                    key);
        }
    }

    private IdempotencyRecord attemptConcurrentStore(
            String scope,
            String key,
            String requestHash,
            CountDownLatch bothReadMissing,
            CountDownLatch allowStore) {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        try {
            return transaction.execute(status -> {
                assertTrue(idempotencyService.find(scope, key).isEmpty());
                jdbcTemplate.update(
                        """
                        INSERT INTO audit_log (action, target_type, target_id, created_at)
                        VALUES ('IDEMPOTENCY_RACE_TEST', 'TEST', ?, ?)
                        """,
                        scope,
                        Timestamp.from(Instant.now()));
                bothReadMissing.countDown();
                await(allowStore);
                return idempotencyService.store(
                        scope,
                        key,
                        requestHash,
                        201,
                        Map.of("reference", "race-result"));
            });
        } catch (IdempotencyReplayException exception) {
            return exception.getStoredResponse();
        }
    }

    private void await(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for concurrent store test");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Concurrent store test was interrupted", exception);
        }
    }

    private String testScope() {
        return "idempotency-test:" + UUID.randomUUID();
    }
}

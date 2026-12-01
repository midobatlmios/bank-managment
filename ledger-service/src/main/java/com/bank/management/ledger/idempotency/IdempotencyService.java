package com.bank.management.ledger.idempotency;

import com.bank.management.common.core.error.BusinessException;
import com.bank.management.common.core.error.ErrorCode;
import java.time.Clock;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Service
public class IdempotencyService {
    private static final Duration RECORD_LIFETIME = Duration.ofDays(7);
    private static final Pattern SHA_256_HEX = Pattern.compile("[0-9a-f]{64}");

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    /**
     * Reads stored responses keeping every number exact: 300.00 stays a BigDecimal with two
     * decimals. The default reader turns it into a double (300.0), so a replay would show a
     * different amount format than the first answer.
     */
    private final ObjectReader exactReader;
    private final Clock clock;

    public IdempotencyService(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper, Clock clock) {
        this.clock = clock;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.exactReader = objectMapper.reader(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    public String hashRequest(Object request) {
        Object jsonValue = objectMapper.convertValue(request, Object.class);
        String canonicalJson = objectMapper.writeValueAsString(canonicalize(jsonValue));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    @Transactional(readOnly = true)
    public Optional<IdempotencyRecord> find(String scope, String key) {
        validateScopeAndKey(scope, key);
        return queryOne(
                """
                SELECT scope, idem_key, request_hash, response_status, response_body, created_at, expires_at
                FROM idempotency_records
                WHERE scope = ? AND idem_key = ? AND expires_at > ?
                """,
                scope,
                key,
                Timestamp.from(Instant.now(clock)));
    }

    public Optional<IdempotencyRecord> find(String scope, String key, String requestHash) {
        validateHash(requestHash);
        Optional<IdempotencyRecord> existing = find(scope, key);
        existing.ifPresent(record -> requireMatchingHash(record, requestHash));
        return existing;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public IdempotencyRecord store(
            String scope,
            String key,
            String requestHash,
            int responseStatus,
            Object responseBody) {
        validateScopeAndKey(scope, key);
        validateHash(requestHash);
        if (responseStatus < 100 || responseStatus > 599) {
            throw new IllegalArgumentException("responseStatus must be between 100 and 599");
        }

        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(RECORD_LIFETIME);
        String serializedBody = objectMapper.writeValueAsString(responseBody);
        try {
            jdbcTemplate.update(
                    """
                    INSERT INTO idempotency_records (
                        scope, idem_key, request_hash, response_status, response_body, created_at, expires_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    scope,
                    key,
                    requestHash,
                    responseStatus,
                    serializedBody,
                    Timestamp.from(now),
                    Timestamp.from(expiresAt));
            return new IdempotencyRecord(
                    scope,
                    key,
                    requestHash,
                    responseStatus,
                    exactReader.readTree(serializedBody),
                    now,
                    expiresAt);
        } catch (DuplicateKeyException exception) {
            // The duplicate-key error left us a shared lock on that row. Read it with FOR SHARE
            // (the lock we already hold), not FOR UPDATE: two racers asking for the exclusive
            // lock would each wait for the other's shared lock, a deadlock (DESIGN §5.1 point 3).
            IdempotencyRecord existing = findForShare(scope, key)
                    .orElseThrow(() -> exception);
            if (!existing.expiresAt().isAfter(now)) {
                jdbcTemplate.update(
                        """
                        UPDATE idempotency_records
                        SET request_hash = ?, response_status = ?, response_body = ?, created_at = ?, expires_at = ?
                        WHERE scope = ? AND idem_key = ?
                        """,
                        requestHash,
                        responseStatus,
                        serializedBody,
                        Timestamp.from(now),
                        Timestamp.from(expiresAt),
                        scope,
                        key);
                return new IdempotencyRecord(
                        scope,
                        key,
                        requestHash,
                        responseStatus,
                        exactReader.readTree(serializedBody),
                        now,
                        expiresAt);
            }

            // A replay signal is handled only after the caller's transaction has rolled back.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            requireMatchingHash(existing, requestHash);
            throw new IdempotencyReplayException(existing);
        }
    }

    private Optional<IdempotencyRecord> findForShare(String scope, String key) {
        return queryOne(
                """
                SELECT scope, idem_key, request_hash, response_status, response_body, created_at, expires_at
                FROM idempotency_records
                WHERE scope = ? AND idem_key = ?
                FOR SHARE
                """,
                scope,
                key);
    }

    private Optional<IdempotencyRecord> queryOne(String sql, Object... parameters) {
        List<IdempotencyRecord> records = jdbcTemplate.query(sql, this::mapRecord, parameters);
        return records.stream().findFirst();
    }

    private IdempotencyRecord mapRecord(ResultSet resultSet, int rowNumber) throws SQLException {
        return new IdempotencyRecord(
                resultSet.getString("scope"),
                resultSet.getString("idem_key"),
                resultSet.getString("request_hash"),
                resultSet.getInt("response_status"),
                exactReader.readTree(resultSet.getString("response_body")),
                resultSet.getTimestamp("created_at").toInstant(),
                resultSet.getTimestamp("expires_at").toInstant());
    }

    private Object canonicalize(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object keys must be strings");
                }
                sorted.put(key, canonicalize(entry.getValue()));
            }
            return sorted;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> ordered = new ArrayList<>();
            iterable.forEach(item -> ordered.add(canonicalize(item)));
            return ordered;
        }
        if (value instanceof BigDecimal decimal) {
            BigDecimal normalized = decimal.stripTrailingZeros();
            return normalized.scale() < 0 ? normalized.setScale(0) : normalized;
        }
        return value;
    }

    private void validateScopeAndKey(String scope, String key) {
        if (scope == null || scope.isBlank() || scope.length() > 60) {
            throw new IllegalArgumentException("scope must be non-blank and at most 60 characters");
        }
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new IllegalArgumentException("key must be non-blank and at most 64 characters");
        }
    }

    private void validateHash(String requestHash) {
        if (requestHash == null || !SHA_256_HEX.matcher(requestHash).matches()) {
            throw new IllegalArgumentException("requestHash must be a lowercase SHA-256 hex digest");
        }
    }

    private void requireMatchingHash(IdempotencyRecord existing, String requestHash) {
        if (!existing.requestHash().equals(requestHash)) {
            throw new BusinessException(
                    ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "The idempotency key was already used for a different request");
        }
    }
}

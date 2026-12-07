package com.bank.management.auth.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 3.1: the Flyway migrations build the auth schema of DESIGN §7, and the database itself
 * enforces the rules that must never be broken (unique email, allowed roles, ...).
 *
 * <p>Why test constraints in SQL and not only in Java: validation in Java can be skipped by a
 * bug or by a second code path; a UNIQUE or CHECK constraint cannot. Every test is rolled back.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AuthSchemaTest {
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void migrationsCreateEveryTable() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                String.class);

        assertThat(tables).contains(
                "users", "refresh_tokens", "password_reset_tokens",
                "audit_log", "outbox_events", "shedlock", "flyway_schema_history");
    }

    @Test
    void newUserGetsSafeDefaults() {
        long id = insertUser("defaults@example.com", "CUSTOMER");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                """
                SELECT must_change_password, status, kyc_status, language, failed_login_attempts, version
                FROM users WHERE id = ?
                """,
                id);
        assertThat(row.get("must_change_password")).isEqualTo(false);
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("kyc_status")).isEqualTo("PENDING");
        assertThat(row.get("language")).isEqualTo("FR");
        assertThat(((Number) row.get("failed_login_attempts")).intValue()).isZero();
        assertThat(((Number) row.get("version")).longValue()).isZero();
    }

    @Test
    void mustChangePasswordCanBeSet() {
        long id = insertUser("staff@example.com", "EMPLOYEE");
        jdbcTemplate.update("UPDATE users SET must_change_password = TRUE WHERE id = ?", id);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT must_change_password FROM users WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @Test
    void emailIsUnique() {
        insertUser("same@example.com", "CUSTOMER");

        assertThatThrownBy(() -> insertUser("same@example.com", "CUSTOMER"))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void phoneIsUniqueButManyUsersMayHaveNone() {
        long first = insertUser("a@example.com", "EMPLOYEE");
        long second = insertUser("b@example.com", "EMPLOYEE"); // two NULL phones are fine

        jdbcTemplate.update("UPDATE users SET phone = '+212600000001' WHERE id = ?", first);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE users SET phone = '+212600000001' WHERE id = ?", second))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void nationalIdHmacIsUnique() {
        long first = insertUser("c@example.com", "CUSTOMER");
        long second = insertUser("d@example.com", "CUSTOMER");
        byte[] hmac = new byte[32];
        hmac[0] = 1;
        setNationalId(first, hmac);

        assertThatThrownBy(() -> setNationalId(second, hmac))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void nationalIdCiphertextNeedsItsHmac() {
        long id = insertUser("e@example.com", "CUSTOMER");

        assertCheckViolated("chk_users_national_id_pair", () -> jdbcTemplate.update(
                "UPDATE users SET national_id_enc = ? WHERE id = ?", new byte[] {1, 2, 3}, id));
    }

    @Test
    void unknownRoleIsRejected() {
        assertCheckViolated("chk_users_role", () -> insertUser("f@example.com", "SUPERUSER"));
    }

    @Test
    void unknownStatusesAreRejected() {
        long id = insertUser("g@example.com", "CUSTOMER");

        assertCheckViolated("chk_users_status",
                () -> jdbcTemplate.update("UPDATE users SET status = 'BANNED' WHERE id = ?", id));
        assertCheckViolated("chk_users_kyc_status",
                () -> jdbcTemplate.update("UPDATE users SET kyc_status = 'MAYBE' WHERE id = ?", id));
    }

    @Test
    void refreshTokenHashIsUniqueAndBelongsToAUser() {
        long userId = insertUser("h@example.com", "CUSTOMER");
        byte[] hash = new byte[32];
        hash[0] = 7;
        insertRefreshToken(userId, hash);

        assertThatThrownBy(() -> insertRefreshToken(userId, hash))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> insertRefreshToken(999_999L, new byte[32]))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void passwordResetTokenHashIsUnique() {
        long userId = insertUser("i@example.com", "CUSTOMER");
        byte[] hash = new byte[32];
        hash[0] = 9;
        insertResetToken(userId, hash);

        assertThatThrownBy(() -> insertResetToken(userId, hash))
                .isInstanceOf(DuplicateKeyException.class);
    }

    /**
     * Spring does not translate MySQL's CHECK error (code 3819) to DataIntegrityViolationException,
     * so the test looks for the constraint's name: it proves <i>which</i> rule stopped the row.
     */
    private static void assertCheckViolated(String constraint, ThrowingCallable statement) {
        assertThatThrownBy(statement)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Check constraint '" + constraint + "' is violated");
    }

    private long insertUser(String email, String role) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO users (first_name, last_name, email, password_hash, role, created_at, updated_at)
                VALUES ('Test', 'User', ?, 'not-a-real-hash', ?, ?, ?)
                """,
                email, role, now, now);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
    }

    private void setNationalId(long userId, byte[] hmac) {
        jdbcTemplate.update(
                "UPDATE users SET national_id_enc = ?, national_id_hmac = ? WHERE id = ?",
                new byte[] {1, 2, 3}, hmac, userId);
    }

    private void insertRefreshToken(long userId, byte[] hash) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO refresh_tokens (user_id, family_id, token_hash, expires_at, created_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                userId, UUID.randomUUID().toString(), hash, now, now);
    }

    private void insertResetToken(long userId, byte[] hash) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO password_reset_tokens (user_id, token_hash, expires_at, created_at)
                VALUES (?, ?, ?, ?)
                """,
                userId, hash, now, now);
    }
}

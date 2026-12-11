package com.bank.management.fraud.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Reads and changes {@code fraud_rules} for the rules API (task 5.6). The pre-check reads the same
 * table through {@code JdbcFraudRuleLoader}, enabled rules only.
 *
 * <p>Every change is <b>one</b> SQL statement, so it is committed when the method returns and the
 * service can empty the rule cache right after (DESIGN §9).
 */
@Repository
public class RuleRepository {
    private static final String COLUMNS =
            "id, code, name, type, parameters, weight, enabled, version, created_at, updated_at";

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<StoredRule> rowMapper = RuleRepository::map;

    public RuleRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** All rules, disabled ones too, in the order they were created. */
    public List<StoredRule> findAll() {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM fraud_rules ORDER BY id", rowMapper);
    }

    public Optional<StoredRule> find(long id) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM fraud_rules WHERE id = ?", rowMapper, id)
                .stream().findFirst();
    }

    public Optional<StoredRule> findByCode(String code) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM fraud_rules WHERE code = ?", rowMapper, code)
                .stream().findFirst();
    }

    /**
     * @throws org.springframework.dao.DuplicateKeyException if the code is taken ({@code uk_fraud_rules_code})
     */
    public void insert(String code, String name, String type, String parametersJson, int weight, boolean enabled,
            Instant now) {
        jdbcTemplate.update("""
                INSERT INTO fraud_rules (code, name, type, parameters, weight, enabled, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, code, name, type, parametersJson, weight, enabled, Timestamp.from(now), Timestamp.from(now));
    }

    /**
     * Changes the rule only if it is still at {@code expectedVersion} (optimistic locking).
     *
     * <p><b>Why:</b> two admins open the same rule; one saves weight 50, the other weight 30. Without
     * the version check the second save would silently undo the first. With it, the second matches no
     * row (the version moved on) and gets a 409: reload, look, decide.
     *
     * @return {@code false} if the rule is no longer at that version
     */
    public boolean update(long id, long expectedVersion, String name, String parametersJson, int weight,
            Instant now) {
        return jdbcTemplate.update("""
                UPDATE fraud_rules SET name = ?, parameters = ?, weight = ?, version = version + 1, updated_at = ?
                WHERE id = ? AND version = ?
                """, name, parametersJson, weight, Timestamp.from(now), id, expectedVersion) == 1;
    }

    /**
     * Turns the rule on or off. {@code enabled <> ?} makes it idempotent: asking twice changes nothing
     * the second time, and two admins clicking at once still give one change.
     *
     * @return {@code true} if the rule changed
     */
    public boolean setEnabled(long id, boolean enabled, Instant now) {
        return jdbcTemplate.update("""
                UPDATE fraud_rules SET enabled = ?, version = version + 1, updated_at = ?
                WHERE id = ? AND enabled <> ?
                """, enabled, Timestamp.from(now), id, enabled) == 1;
    }

    private static StoredRule map(ResultSet row, int number) throws SQLException {
        return new StoredRule(
                row.getLong("id"),
                row.getString("code"),
                row.getString("name"),
                row.getString("type"),
                row.getString("parameters"),
                row.getInt("weight"),
                row.getBoolean("enabled"),
                row.getLong("version"),
                row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("updated_at").toInstant());
    }

    /** One {@code fraud_rules} row, as stored. {@code parameters} is the JSON text. */
    public record StoredRule(
            long id,
            String code,
            String name,
            String type,
            String parameters,
            int weight,
            boolean enabled,
            long version,
            Instant createdAt,
            Instant updatedAt) {
    }
}

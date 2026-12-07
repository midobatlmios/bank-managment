package com.bank.management.auth.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bank.management.auth.user.UserEvents;
import com.bank.management.auth.user.UserRepository;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

/**
 * The first-admin seed (DESIGN §17). The seeder is built by hand with different settings; each
 * test runs in a transaction that is rolled back, so every test starts with no admin at all.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AdminSeederTest {
    private static final String PASSWORD = "Initial-Admin-2026";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private UserEvents userEvents;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private AdminSeeder seeder(String password) {
        return new AdminSeeder(userRepository, passwordEncoder, userEvents, transactionManager, clock,
                " Admin@Bank.Local ", password);
    }

    @Test
    void createsTheFirstAdminWithATemporaryPassword() {
        assertThat(seeder(PASSWORD).seed()).isTrue();

        Map<String, Object> admin = jdbcTemplate.queryForMap("SELECT * FROM users WHERE role = 'ADMIN'");
        assertThat(admin.get("email")).isEqualTo("admin@bank.local");
        assertThat(admin.get("status")).isEqualTo("ACTIVE");
        assertThat(admin.get("must_change_password")).isEqualTo(true);
        assertThat(passwordEncoder.matches(PASSWORD, (String) admin.get("password_hash"))).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT event_type FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ?",
                String.class, admin.get("id").toString())).isEqualTo("user.registered");
    }

    /** It runs at every start: never a second admin, never a reset of the first one's password. */
    @Test
    void runningAgainChangesNothing() {
        seeder(PASSWORD).seed();
        String hashBefore = jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE role = 'ADMIN'", String.class);

        assertThat(seeder("Another-Password-9").seed()).isFalse();

        assertThat(admins()).isOne();
        assertThat(jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE role = 'ADMIN'", String.class))
                .isEqualTo(hashBefore);
    }

    @Test
    void withoutAPasswordNothingIsCreated() {
        assertThat(seeder("").seed()).isFalse();
        assertThat(seeder(null).seed()).isFalse();

        assertThat(admins()).isZero();
    }

    @Test
    void aTooShortPasswordStopsTheStartup() {
        assertThatThrownBy(() -> seeder("Short1").seed())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("INITIAL_ADMIN_PASSWORD");
        assertThat(admins()).isZero();
    }

    private int admins() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE role = 'ADMIN'", Integer.class);
    }
}

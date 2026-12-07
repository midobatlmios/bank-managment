package com.bank.management.auth.staff;

import com.bank.management.auth.crypto.BcryptLimit;
import com.bank.management.auth.signup.UserRegisteredEvent;
import com.bank.management.auth.user.Language;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserEvents;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.core.mask.Mask;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first ADMIN at startup, if there is no admin yet (DESIGN §17 "Seed data").
 *
 * <p>Why Java and not a Flyway SQL seed: the password comes from an environment variable and must
 * be BCrypt-hashed, which plain SQL can't do. Why "only if no admin exists": it runs at every
 * start, and must never create a second admin or reset the password of the existing one.
 *
 * <p>The password is temporary ({@code must_change_password = true}): whoever reads the
 * environment variable can log in once, and must then choose a password only they know.
 *
 * <p>No {@code INITIAL_ADMIN_PASSWORD} and no admin yet: a warning, and the service starts
 * anyway (customers can still sign up). A password that is set but too short is a mistake in
 * the configuration: the service refuses to start.
 *
 * <p>Off in tests ({@code banking.admin-seed.enabled=false}): the test database is wiped before
 * each test class, after the application has started, so a seeded admin would vanish anyway.
 * Tests call {@link #seed()} directly.
 */
@Component
@ConditionalOnProperty(name = "banking.admin-seed.enabled", havingValue = "true", matchIfMissing = true)
public class AdminSeeder implements ApplicationRunner {
    private static final Logger LOGGER = LoggerFactory.getLogger(AdminSeeder.class);
    private static final int MIN_PASSWORD_LENGTH = 10;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserEvents userEvents;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final String email;
    private final String password;

    public AdminSeeder(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            UserEvents userEvents,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${banking.admin-seed.email}") String email,
            @Value("${banking.admin-seed.password:}") String password) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.userEvents = userEvents;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.email = email.trim().toLowerCase(Locale.ROOT);
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    /** @return true if an admin was created now */
    public boolean seed() {
        if (userRepository.existsByRole(Role.ADMIN)) {
            return false;
        }
        if (password == null || password.isBlank()) {
            LOGGER.warn("No ADMIN user exists and INITIAL_ADMIN_PASSWORD is not set: no admin was created. "
                    + "Set it and restart to create the first admin (see README).");
            return false;
        }
        if (password.length() < MIN_PASSWORD_LENGTH || !BcryptLimit.fits(password)) {
            throw new IllegalStateException("INITIAL_ADMIN_PASSWORD must be 10 to 72 bytes long");
        }

        Boolean created = transaction.execute(status -> {
            // Checked again inside the transaction: another instance may have just seeded.
            if (userRepository.existsByRole(Role.ADMIN) || userRepository.existsByEmail(email)) {
                return false;
            }
            Instant now = clock.instant();
            User admin = userRepository.saveAndFlush(User.newStaff(
                    "System", "Administrator", email, passwordEncoder.encode(password), Role.ADMIN, Language.EN, now));
            userEvents.publish("user.registered", admin, new UserRegisteredEvent(
                    admin.getId(), admin.getEmail(), admin.getFirstName(), admin.getLanguage().name(), admin.getRole().name()), now);
            LOGGER.info("First ADMIN created userId={} email={}; the password must be changed at first login",
                    admin.getId(), Mask.email(admin.getEmail()));
            return true;
        });
        return Boolean.TRUE.equals(created);
    }
}

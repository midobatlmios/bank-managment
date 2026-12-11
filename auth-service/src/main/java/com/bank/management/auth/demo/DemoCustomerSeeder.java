package com.bank.management.auth.demo;

import com.bank.management.auth.crypto.BcryptLimit;
import com.bank.management.auth.crypto.NationalIdCipher;
import com.bank.management.auth.staff.AdminSeeder;
import com.bank.management.auth.user.KycStatus;
import com.bank.management.auth.user.Language;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Profile {@code demo} only (DESIGN §17, task 6.3): the customers the load tests log in as.
 * {@code customer0001@demo.bank.local} to {@code customer1000@demo.bank.local}, KYC VERIFIED, all with
 * the password {@code DEMO_PASSWORD}. The ledger's demo profile then gives each one an account and money.
 *
 * <p><b>No {@code user.*} events, on purpose.</b> notification-service learns a user's email address only
 * from {@code user.registered}. Without it, the load tests' transfers make in-app notifications but never
 * an email: thousands of emails would hit Mailtrap's limits (task 4.14) and prove nothing.
 *
 * <p><b>One BCrypt hash for all.</b> Same password, so one hash works for every user. Hashing it 1,000
 * times would cost about 100 s at each start, for nothing.
 *
 * <p>Runs again without harm: users that exist are skipped. {@link #isReady()} tells the ledger when the
 * list is complete.
 */
@Component
@Profile("demo")
public class DemoCustomerSeeder implements ApplicationRunner {
    static final String EMAIL_DOMAIN = "@demo.bank.local";
    private static final Logger LOGGER = LoggerFactory.getLogger(DemoCustomerSeeder.class);
    private static final int BATCH_SIZE = 100;
    private static final int MIN_PASSWORD_LENGTH = 10;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final NationalIdCipher nationalIdCipher;
    private final ObjectProvider<AdminSeeder> adminSeeder;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final int customers;
    private final String password;
    private final boolean seedOnStartup;

    private volatile boolean ready;

    public DemoCustomerSeeder(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            NationalIdCipher nationalIdCipher,
            ObjectProvider<AdminSeeder> adminSeeder,
            PlatformTransactionManager transactionManager,
            Clock clock,
            @Value("${banking.demo.customers:1000}") int customers,
            @Value("${banking.demo.password:}") String password,
            @Value("${banking.demo.seed-on-startup:true}") boolean seedOnStartup) {
        if (customers < 1 || customers > 9999) {
            throw new IllegalStateException("banking.demo.customers must be 1 to 9999");
        }
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.nationalIdCipher = nationalIdCipher;
        this.adminSeeder = adminSeeder;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.customers = customers;
        this.password = password;
        this.seedOnStartup = seedOnStartup;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (seedOnStartup) {
            seed();
        }
    }

    /** @return how many customers were created now (0 when they all exist already) */
    public int seed() {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || !BcryptLimit.fits(password)) {
            throw new IllegalStateException(
                    "The demo profile needs DEMO_PASSWORD, 10 to 72 bytes: the load tests log in with it");
        }
        // The admin "verifies" the demo customers. Created first if this is a fresh database.
        adminSeeder.ifAvailable(AdminSeeder::seed);
        long reviewerId = userRepository.findFirstByRoleOrderByIdAsc(Role.ADMIN)
                .orElseThrow(() -> new IllegalStateException(
                        "The demo profile needs the admin (set INITIAL_ADMIN_PASSWORD)"))
                .getId();

        String passwordHash = passwordEncoder.encode(password);
        int created = 0;
        for (int first = 1; first <= customers; first += BATCH_SIZE) {
            int from = first;
            int to = Math.min(first + BATCH_SIZE - 1, customers);
            // One transaction per 100 users: short transactions, and a crash keeps what is done.
            Integer batch = transaction.execute(status -> createMissing(from, to, passwordHash, reviewerId));
            created += batch == null ? 0 : batch;
        }
        ready = true;
        LOGGER.info("Demo customers ready: {} in all, {} created now", customers, created);
        return created;
    }

    private int createMissing(int from, int to, String passwordHash, long reviewerId) {
        Instant now = clock.instant();
        int created = 0;
        for (int number = from; number <= to; number++) {
            String email = email(number);
            if (userRepository.existsByEmail(email)) {
                continue;
            }
            // Made-up, unique per number, and clearly not real: phone +2126 0000 0001, national ID DEMO0001.
            String nationalId = "DEMO%04d".formatted(number);
            User user = User.newCustomer(
                    "Demo",
                    "Customer %04d".formatted(number),
                    email,
                    passwordHash,
                    "+2126%08d".formatted(number),
                    nationalIdCipher.encrypt(nationalId),
                    nationalIdCipher.fingerprint(nationalId),
                    LocalDate.of(1990, 1, 1),
                    Language.EN,
                    now);
            user.decideKyc(KycStatus.VERIFIED, "Demo data", reviewerId, now);
            userRepository.save(user);
            created++;
        }
        return created;
    }

    /** True once {@link #seed()} has finished: before that, the list is not complete. */
    public boolean isReady() {
        return ready;
    }

    /** The demo customers' emails, in order. */
    public List<String> emails() {
        List<String> emails = new ArrayList<>(customers);
        for (int number = 1; number <= customers; number++) {
            emails.add(email(number));
        }
        return emails;
    }

    static String email(int number) {
        return "customer%04d%s".formatted(number, EMAIL_DOMAIN);
    }
}

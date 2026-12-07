package com.bank.management.auth.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.session.SessionService;
import com.bank.management.auth.test.TestClock;
import com.nimbusds.jwt.SignedJWT;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 3.4: {@code POST /auth/login}, lockout after 5 failures, unlock after 15 minutes.
 * Users are created through the real signup endpoint, each test with its own email.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginControllerTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(500_000);
    private static final String PASSWORD = "Correct-Horse-7";
    private static final String WRONG = "Wrong-Horse-7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestClock clock;

    // ---------------------------------------------------------------- success

    @Test
    void successReturnsTokenAndRefreshCookie() throws Exception {
        String email = newUser();

        MvcResult result = login(email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.mustChangePassword").value(false))
                .andReturn();

        // The cookie, with every attribute of DESIGN §6.1.
        String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cookie)
                .startsWith("refresh_token=")
                .contains("Path=/auth", "Max-Age=604800", "Secure", "HttpOnly", "SameSite=Strict");

        // The database holds only the hash of that token, valid 7 days, in a new family.
        String rawToken = cookie.substring("refresh_token=".length(), cookie.indexOf(';'));
        assertThat(rawToken).hasSize(43); // 32 random bytes, Base64url without padding
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM refresh_tokens WHERE token_hash = ?", (Object) SessionService.hash(rawToken));
        assertThat(row.get("user_id")).isEqualTo(((Number) userRow(email).get("id")).longValue());
        assertThat(row.get("revoked_at")).isNull();
        Instant created = ((java.time.LocalDateTime) row.get("created_at")).toInstant(java.time.ZoneOffset.UTC);
        Instant expires = ((java.time.LocalDateTime) row.get("expires_at")).toInstant(java.time.ZoneOffset.UTC);
        assertThat(Duration.between(created, expires)).isEqualTo(Duration.ofDays(7));
        assertThat(result.getResponse().getContentAsString()).doesNotContain(rawToken);

        Map<String, Object> user = userRow(email);
        assertThat(user.get("last_login_at")).isNotNull();
        assertThat(((Number) user.get("failed_login_attempts")).intValue()).isZero();
    }

    @Test
    void emailIsNotCaseSensitive() throws Exception {
        String email = newUser();

        login(email.toUpperCase(), PASSWORD).andExpect(status().isOk());
    }

    /** Each login is its own session: a new token family, so logging out one device (3.5) leaves the others. */
    @Test
    void everyLoginStartsANewFamily() throws Exception {
        String email = newUser();
        login(email, PASSWORD).andExpect(status().isOk());
        login(email, PASSWORD).andExpect(status().isOk());

        Integer families = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT family_id) FROM refresh_tokens WHERE user_id = ?",
                Integer.class, userRow(email).get("id"));
        assertThat(families).isEqualTo(3); // signup + 2 logins
    }

    // ---------------------------------------------------------------- failures

    @Test
    void wrongPasswordIs401AndCounted() throws Exception {
        String email = newUser();

        login(email, WRONG)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        // The counter really went up: the transaction committed even though the answer is an error.
        assertThat(failures(email)).isEqualTo(1);
    }

    /** Same code and message as a wrong password: the answer never says whether the email exists. */
    @Test
    void unknownEmailLooksExactlyLikeAWrongPassword() throws Exception {
        String email = newUser();
        String wrongPassword = body(login(email, WRONG));
        String unknownEmail = body(login("nobody." + SEQUENCE.incrementAndGet() + "@example.com", PASSWORD)
                .andExpect(status().isUnauthorized()));

        assertThat(objectMapper.readTree(unknownEmail).get("message"))
                .isEqualTo(objectMapper.readTree(wrongPassword).get("message"));
        assertThat(objectMapper.readTree(unknownEmail).get("code").asText()).isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void successResetsTheFailureCount() throws Exception {
        String email = newUser();
        for (int i = 0; i < 4; i++) {
            login(email, WRONG).andExpect(status().isUnauthorized());
        }
        assertThat(failures(email)).isEqualTo(4);

        login(email, PASSWORD).andExpect(status().isOk());

        assertThat(failures(email)).isZero();
        // So 4 more failures don't lock: the limit is 5 *in a row*.
        for (int i = 0; i < 4; i++) {
            login(email, WRONG).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD).andExpect(status().isOk());
    }

    /** BCrypt can't read more than 72 bytes: such a password is simply wrong, never a 500. */
    @Test
    void passwordLongerThanBcryptCanReadIsJustWrong() throws Exception {
        String email = newUser();

        login(email, "é".repeat(50)).andExpect(status().isUnauthorized());
    }

    @Test
    void missingFieldsAre400() throws Exception {
        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@b.c\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("password"));
    }

    // ---------------------------------------------------------------- lockout (fixed clock)

    @Test
    void fiveFailuresLockForFifteenMinutesThenUnlock() throws Exception {
        String email = newUser();
        Instant start = wholeSecondNow();
        clock.pinAt(start);

        for (int i = 1; i <= 5; i++) {
            login(email, WRONG).andExpect(status().isUnauthorized());
        }
        assertThat(lockedUntil(email)).isEqualTo(start.plus(Duration.ofMinutes(15)));

        // Even the right password is refused while the lockout runs, and the attempt isn't counted.
        login(email, PASSWORD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        clock.advance(Duration.ofMinutes(15).minusSeconds(1));
        login(email, PASSWORD).andExpect(status().isForbidden());

        clock.advance(Duration.ofSeconds(1));
        login(email, PASSWORD).andExpect(status().isOk());
        assertThat(lockedUntil(email)).isNull();
    }

    /**
     * During a lockout the answer is ACCOUNT_LOCKED for every password. If a right guess answered
     * differently, the lockout would still let an attacker test passwords.
     */
    @Test
    void duringLockoutRightAndWrongPasswordsGetTheSameAnswer() throws Exception {
        String email = newUser();
        clock.pinAt(wholeSecondNow());
        for (int i = 1; i <= 5; i++) {
            login(email, WRONG);
        }

        String wrong = body(login(email, WRONG).andExpect(status().isForbidden()));
        String right = body(login(email, PASSWORD).andExpect(status().isForbidden()));

        assertThat(objectMapper.readTree(right).get("message")).isEqualTo(objectMapper.readTree(wrong).get("message"));
        assertThat(failures(email)).isZero(); // reset at the lock, and attempts during it aren't counted
    }

    /** After the lockout the user gets a fresh set of 5 tries, not just one. */
    @Test
    void afterTheLockoutTheCountStartsAgain() throws Exception {
        String email = newUser();
        clock.pinAt(wholeSecondNow());
        for (int i = 1; i <= 5; i++) {
            login(email, WRONG);
        }
        clock.advance(Duration.ofMinutes(15));

        for (int i = 1; i <= 4; i++) {
            login(email, WRONG).andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD).andExpect(status().isOk());
    }

    /**
     * 10 wrong passwords at the same moment. Thanks to {@code FOR UPDATE} they are counted one by
     * one: exactly 5 get "invalid" (the 5th locks), the other 5 find the lockout. Without the row
     * lock, parallel guesses could overwrite each other's count and get more than 5 tries.
     */
    @Test
    void parallelGuessesCannotGetMoreThanFiveTries() throws Exception {
        String email = newUser();
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return login(email, WRONG).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            Map<Integer, Integer> statuses = new HashMap<>();
            for (Future<Integer> result : results) {
                statuses.merge(result.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            }

            assertThat(statuses).isEqualTo(Map.of(401, 5, 403, 5));
            assertThat(lockedUntil(email)).isNotNull();
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- other states

    @Test
    void temporaryPasswordIsSaidInTheResponseAndTheToken() throws Exception {
        String email = newUser();
        jdbcTemplate.update("UPDATE users SET must_change_password = TRUE WHERE email = ?", email);

        String response = body(login(email, PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.mustChangePassword").value(true)));

        SignedJWT token = SignedJWT.parse(objectMapper.readTree(response).get("accessToken").asText());
        assertThat(token.getJWTClaimsSet().getBooleanClaim("pwdChange")).isTrue();
    }

    /** Locked by an admin: only someone with the right password learns it; others get the usual 401. */
    @Test
    void adminLockedAccountIsRefused() throws Exception {
        String email = newUser();
        jdbcTemplate.update("UPDATE users SET status = 'LOCKED' WHERE email = ?", email);

        login(email, WRONG).andExpect(status().isUnauthorized());
        login(email, PASSWORD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
    }

    // ---------------------------------------------------------------- helpers

    private String newUser() throws Exception {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "login" + n + "@example.com");
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", "+2127" + String.format("%08d", n));
        body.put("nationalId", "CD" + String.format("%06d", n));
        body.put("dateOfBirth", "1995-04-12");
        mockMvc.perform(post("/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated());
        return body.get("email").toString();
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    /**
     * MySQL DATETIME(6) keeps microseconds and <i>rounds</i> anything finer. Instant.now() can have
     * nanoseconds, so a stored "locked until" could come back a fraction of a microsecond later
     * than the time we pinned, and "exactly 15 minutes later" would still look locked.
     */
    private static Instant wholeSecondNow() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private Map<String, Object> userRow(String email) {
        return jdbcTemplate.queryForMap("SELECT * FROM users WHERE email = ?", email);
    }

    private int failures(String email) {
        return ((Number) userRow(email).get("failed_login_attempts")).intValue();
    }

    private Instant lockedUntil(String email) {
        Timestamp value = jdbcTemplate.queryForObject(
                "SELECT locked_until FROM users WHERE email = ?", Timestamp.class, email);
        return value == null ? null : value.toInstant();
    }
}

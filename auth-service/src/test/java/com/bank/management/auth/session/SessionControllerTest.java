package com.bank.management.auth.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.test.TestClock;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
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

/** Task 3.5: refresh rotation inside a family, reuse detection, logout. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionControllerTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(700_000);
    private static final String PASSWORD = "Correct-Horse-7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TestClock clock;

    // ---------------------------------------------------------------- normal rotation

    @Test
    void refreshRotatesWithinTheSameFamily() throws Exception {
        String first = signupAndGetToken(newEmail());

        MvcResult result = refresh(first)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("CUSTOMER"))
                .andReturn();
        String second = tokenFromCookie(result);

        assertThat(second).isNotEqualTo(first);
        Map<String, Object> old = tokenRow(first);
        Map<String, Object> next = tokenRow(second);
        assertThat(next.get("family_id")).isEqualTo(old.get("family_id"));
        assertThat(old.get("revoked_at")).isNotNull();
        assertThat(old.get("replaced_by_id")).isEqualTo(next.get("id"));
        assertThat(next.get("revoked_at")).isNull();
    }

    @Test
    void theNewTokenWorksAndTheOldOneDoesNot() throws Exception {
        String first = signupAndGetToken(newEmail());
        String second = tokenFromCookie(refresh(first).andExpect(status().isOk()).andReturn());

        String third = tokenFromCookie(refresh(second).andExpect(status().isOk()).andReturn());

        assertThat(third).isNotEqualTo(second).isNotEqualTo(first);
        assertThat(familySize(third)).isEqualTo(3);
    }

    /** The user is read again on refresh: a role change shows up in the next access token. */
    @Test
    void refreshedTokenHasTheCurrentRoleAndFlags() throws Exception {
        String email = newEmail();
        String token = signupAndGetToken(email);
        jdbcTemplate.update(
                "UPDATE users SET role = 'EMPLOYEE', must_change_password = TRUE WHERE email = ?", email);

        String body = refresh(token).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        SignedJWT jwt = SignedJWT.parse(objectMapper.readTree(body).get("accessToken").asText());
        assertThat(jwt.getJWTClaimsSet().getStringListClaim("roles")).containsExactly("EMPLOYEE");
        assertThat(jwt.getJWTClaimsSet().getBooleanClaim("pwdChange")).isTrue();
    }

    // ---------------------------------------------------------------- reuse detection

    /**
     * A used-up token comes back: someone copied it. The whole family is revoked, so the token
     * that replaced it stops working too, whoever holds it.
     */
    @Test
    void reusingAnOldTokenRevokesTheWholeFamily() throws Exception {
        String first = signupAndGetToken(newEmail());
        String second = tokenFromCookie(refresh(first).andExpect(status().isOk()).andReturn());

        refresh(first)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));

        // The revocation was committed even though the answer was an error.
        assertThat(activeTokensInFamily(second)).isZero();
        refresh(second).andExpect(status().isUnauthorized());
    }

    /** Reuse ends only the stolen family: the same user's other devices stay logged in. */
    @Test
    void reuseDoesNotTouchOtherFamilies() throws Exception {
        String email = newEmail();
        String phone = signupAndGetToken(email);
        String laptop = loginAndGetToken(email);
        String phoneNext = tokenFromCookie(refresh(phone).andExpect(status().isOk()).andReturn());

        refresh(phone).andExpect(status().isUnauthorized()); // reuse on the phone family

        refresh(phoneNext).andExpect(status().isUnauthorized());
        refresh(laptop).andExpect(status().isOk());
    }

    /**
     * Two refreshes with the same token at the same moment. The row lock makes them take turns:
     * the first rotates, the second finds a used-up token and treats it as reuse. That is the
     * strict rule of §6.1: never two valid children from one token. (The price: two browser tabs
     * refreshing at the same instant log the user out. The frontend avoids it by sharing one
     * refresh call, §15.)
     */
    @Test
    void parallelRefreshesWithOneTokenNeverGiveTwoSessions() throws Exception {
        String token = signupAndGetToken(newEmail());
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return refresh(token).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            Map<Integer, Integer> statuses = new HashMap<>();
            for (Future<Integer> result : results) {
                statuses.merge(result.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            }

            assertThat(statuses).isEqualTo(Map.of(200, 1, 401, threads - 1));
            assertThat(activeTokensInFamily(token)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- other refusals

    @Test
    void missingOrUnknownCookieIs401() throws Exception {
        mockMvc.perform(post("/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        refresh("not-a-real-token").andExpect(status().isUnauthorized());
    }

    @Test
    void tokenExpiresAfterSevenDays() throws Exception {
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS); // DATETIME(6) rounds finer values
        clock.pinAt(start);
        String first = signupAndGetToken(newEmail());

        clock.advance(Duration.ofDays(7).minusSeconds(1));
        String second = tokenFromCookie(refresh(first).andExpect(status().isOk()).andReturn());

        // The new token has its own 7 days from now; at exactly 7 days it's over.
        clock.advance(Duration.ofDays(7));
        refresh(second)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    @Test
    void lockedUserCannotRefreshAndTheFamilyEnds() throws Exception {
        String email = newEmail();
        String token = signupAndGetToken(email);
        jdbcTemplate.update("UPDATE users SET status = 'LOCKED' WHERE email = ?", email);

        refresh(token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        assertThat(activeTokensInFamily(token)).isZero();
    }

    // ---------------------------------------------------------------- logout

    @Test
    void logoutRevokesTheFamilyAndClearsTheCookie() throws Exception {
        String first = signupAndGetToken(newEmail());
        String second = tokenFromCookie(refresh(first).andExpect(status().isOk()).andReturn());

        mockMvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", second)))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.startsWith("refresh_token=;"),
                                org.hamcrest.Matchers.containsString("Max-Age=0"),
                                org.hamcrest.Matchers.containsString("Path=/auth"))));

        assertThat(activeTokensInFamily(second)).isZero();
        refresh(second).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutEndsOnlyThisDevice() throws Exception {
        String email = newEmail();
        String phone = signupAndGetToken(email);
        String laptop = loginAndGetToken(email);

        mockMvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", phone)))
                .andExpect(status().isNoContent());

        refresh(phone).andExpect(status().isUnauthorized());
        refresh(laptop).andExpect(status().isOk());
    }

    /** Logging out twice, or with no cookie at all, is not an error. */
    @Test
    void logoutIsAlwaysSafeToRepeat() throws Exception {
        String token = signupAndGetToken(newEmail());

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", token)))
                    .andExpect(status().isNoContent());
        }
        mockMvc.perform(post("/auth/logout")).andExpect(status().isNoContent());
        mockMvc.perform(post("/auth/logout").cookie(new Cookie("refresh_token", "unknown")))
                .andExpect(status().isNoContent());
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions refresh(String token) throws Exception {
        return mockMvc.perform(post("/auth/refresh").cookie(new Cookie("refresh_token", token)));
    }

    private String newEmail() {
        return "session" + SEQUENCE.incrementAndGet() + "@example.com";
    }

    private String signupAndGetToken(String email) throws Exception {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", "+2125" + String.format("%08d", n));
        body.put("nationalId", "EF" + String.format("%06d", n));
        body.put("dateOfBirth", "1995-04-12");
        return tokenFromCookie(mockMvc.perform(post("/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn());
    }

    private String loginAndGetToken(String email) throws Exception {
        return tokenFromCookie(mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn());
    }

    private static String tokenFromCookie(MvcResult result) {
        String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cookie).startsWith("refresh_token=");
        return cookie.substring("refresh_token=".length(), cookie.indexOf(';'));
    }

    private Map<String, Object> tokenRow(String rawToken) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM refresh_tokens WHERE token_hash = ?", (Object) SessionService.hash(rawToken));
    }

    private int familySize(String rawToken) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE family_id = ?", Integer.class, tokenRow(rawToken).get("family_id"));
    }

    private int activeTokensInFamily(String rawToken) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE family_id = ? AND revoked_at IS NULL",
                Integer.class, tokenRow(rawToken).get("family_id"));
    }
}

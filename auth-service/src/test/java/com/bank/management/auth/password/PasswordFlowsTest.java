package com.bank.management.auth.password;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.jwt.AccessTokenSubject;
import com.bank.management.auth.jwt.JwtService;
import com.bank.management.auth.session.SessionService;
import com.bank.management.auth.test.FakeResetEmailSender;
import com.bank.management.auth.test.FakeResetEmailSender.SentEmail;
import com.bank.management.auth.test.TestClock;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 3.8: forgot, reset and change password, with a fake mail sender that records the email
 * (and so the link) the user would have received.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordFlowsTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(1_300_000);
    private static final String PASSWORD = "Correct-Horse-7";
    private static final String NEW_PASSWORD = "New-Battery-Staple-8";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FakeResetEmailSender mailbox;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TestClock clock;

    // ================================================================ forgot-password

    @Test
    void knownEmailGetsAResetLink() throws Exception {
        Person user = signup();

        forgot(user.email()).andExpect(status().isAccepted());

        SentEmail mail = mailbox.lastTo(user.email()).orElseThrow();
        assertThat(mail.firstName()).isEqualTo("Amina");
        assertThat(mail.link()).startsWith("http://localhost:5173/reset-password?token=");
        // Only the hash is in the database, valid 30 minutes.
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM password_reset_tokens WHERE token_hash = ?", (Object) SessionService.hash(mail.token()));
        assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(user.id());
        assertThat(row.get("used_at")).isNull();
    }

    /** No account enumeration: same status and body for a known and an unknown email; no email for the unknown. */
    @Test
    void unknownEmailGetsExactlyTheSameAnswer() throws Exception {
        Person user = signup();
        String unknown = "nobody" + SEQUENCE.incrementAndGet() + "@example.com";

        String known = forgot(user.email()).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String other = forgot(unknown).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();

        assertThat(other).isEqualTo(known);
        assertThat(mailbox.sentTo(unknown)).isEmpty();
    }

    @Test
    void lockedAccountGetsNoLink() throws Exception {
        Person user = signup();
        jdbcTemplate.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", user.id());

        forgot(user.email()).andExpect(status().isAccepted());

        assertThat(mailbox.sentTo(user.email())).isEmpty();
    }

    // ================================================================ reset-password

    @Test
    void resetSetsTheNewPasswordAndEndsEverySession() throws Exception {
        Person user = signup();
        forgot(user.email());
        String token = mailbox.lastTo(user.email()).orElseThrow().token();

        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());

        login(user.email(), NEW_PASSWORD).andExpect(status().isOk());
        login(user.email(), PASSWORD).andExpect(status().isUnauthorized());
        // The session from before the reset is over.
        refresh(user.refreshToken()).andExpect(status().isUnauthorized());
        assertThat(lastEventType(user.id())).isEqualTo("user.password-changed");
    }

    @Test
    void aLinkWorksOnlyOnce() throws Exception {
        Person user = signup();
        forgot(user.email());
        String token = mailbox.lastTo(user.email()).orElseThrow().token();
        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());

        reset(token, "Third-Password-99")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("token"));
    }

    /** After a reset, an older link from an earlier email doesn't work either. */
    @Test
    void olderLinksStopWorkingAfterAReset() throws Exception {
        Person user = signup();
        forgot(user.email());
        String older = mailbox.lastTo(user.email()).orElseThrow().token();
        forgot(user.email());
        String newer = mailbox.lastTo(user.email()).orElseThrow().token();

        reset(newer, NEW_PASSWORD).andExpect(status().isNoContent());

        reset(older, "Third-Password-99").andExpect(status().isBadRequest());
    }

    @Test
    void linkExpiresAfterThirtyMinutes() throws Exception {
        Person first = signup();
        Person second = signup();
        clock.pinAt(Instant.now().truncatedTo(ChronoUnit.SECONDS)); // DATETIME(6) rounds finer values
        forgot(first.email());
        forgot(second.email());

        clock.advance(Duration.ofMinutes(30).minusSeconds(1));
        reset(mailbox.lastTo(first.email()).orElseThrow().token(), NEW_PASSWORD).andExpect(status().isNoContent());

        clock.advance(Duration.ofSeconds(1));
        reset(mailbox.lastTo(second.email()).orElseThrow().token(), NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("token"));
    }

    @Test
    void resetRules() throws Exception {
        Person user = signup();
        forgot(user.email());
        String token = mailbox.lastTo(user.email()).orElseThrow().token();

        reset("not-a-real-token", NEW_PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("token"));
        reset(token, "weakpassword").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.hasItem("newPassword")));
        reset(token, PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("newPassword"))
                .andExpect(jsonPath("$.errors[0].message").value("must be different from the current password"));
        // None of the refusals used the link up.
        reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
    }

    // ================================================================ change-password

    @Test
    void changeGivesAFreshSessionAndEndsTheOthers() throws Exception {
        Person user = signup();
        String otherDevice = loginCookie(user.email(), PASSWORD);

        MvcResult result = change(user.accessToken(), PASSWORD, NEW_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.startsWith("refresh_token=")))
                .andReturn();
        String newCookie = cookieOf(result);

        refresh(user.refreshToken()).andExpect(status().isUnauthorized());
        refresh(otherDevice).andExpect(status().isUnauthorized());
        refresh(newCookie).andExpect(status().isOk());
        login(user.email(), NEW_PASSWORD).andExpect(status().isOk());
        assertThat(lastEventType(user.id())).isEqualTo("user.password-changed");
    }

    /** A wrong current password is counted like a failed login, and that count is kept (no rollback). */
    @Test
    void wrongCurrentPasswordIsCounted() throws Exception {
        Person user = signup();

        change(user.accessToken(), "Wrong-Horse-7", NEW_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("currentPassword"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT failed_login_attempts FROM users WHERE id = ?", Integer.class, user.id())).isEqualTo(1);
    }

    /** Someone holding a stolen access token can't guess the password behind it forever. */
    @Test
    void fiveWrongCurrentPasswordsLockTheAccount() throws Exception {
        Person user = signup();
        for (int i = 0; i < 5; i++) {
            change(user.accessToken(), "Wrong-Horse-7", NEW_PASSWORD).andExpect(status().isBadRequest());
        }

        change(user.accessToken(), PASSWORD, NEW_PASSWORD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));
        login(user.email(), PASSWORD).andExpect(status().isForbidden());
    }

    @Test
    void changeRules() throws Exception {
        Person user = signup();

        change(user.accessToken(), PASSWORD, PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("newPassword"));
        change(user.accessToken(), PASSWORD, "nodigitsHere")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("newPassword"));
        mockMvc.perform(post("/auth/change-password").contentType(MediaType.APPLICATION_JSON)
                        .content(body(PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isUnauthorized());
    }

    /**
     * Task 3.7 + 3.8: a new staff member logs in with the temporary password, can only change it,
     * and then works normally. The fresh token has the EMPLOYEE role and no pwdChange.
     */
    @Test
    void newStaffMemberChangesTheTemporaryPasswordThenWorks() throws Exception {
        Person admin = signup();
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.id());
        String adminToken = jwtService.issueAccessToken(
                new AccessTokenSubject(admin.id(), admin.email(), Set.of("ADMIN"), false)).value();
        String email = "colleague" + SEQUENCE.incrementAndGet() + "@bank.example";
        String created = mockMvc.perform(post("/api/staff").contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email, "firstName", "Karim", "lastName", "Idrissi", "role", "EMPLOYEE"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String temporary = objectMapper.readTree(created).get("temporaryPassword").asText();

        String limited = accessTokenOf(login(email, temporary).andExpect(status().isOk()).andReturn());
        apiMe(limited).andExpect(status().isForbidden());

        String fresh = accessTokenOf(change(limited, temporary, NEW_PASSWORD).andExpect(status().isOk()).andReturn());

        assertThat(SignedJWT.parse(fresh).getJWTClaimsSet().getClaim("pwdChange")).isNull();
        assertThat(SignedJWT.parse(fresh).getJWTClaimsSet().getStringListClaim("roles")).containsExactly("EMPLOYEE");
        apiMe(fresh).andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(false));
        mockMvc.perform(post("/api/users/search").contentType(MediaType.APPLICATION_JSON).content("{}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fresh))
                .andExpect(status().isOk());
    }

    // ================================================================ helpers

    private record Person(long id, String email, String accessToken, String refreshToken) {
    }

    private Person signup() throws Exception {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "pwd" + n + "@example.com");
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", "+2126" + String.format("%08d", n));
        body.put("nationalId", "PW" + String.format("%07d", n));
        body.put("dateOfBirth", "1995-04-12");
        MvcResult result = mockMvc.perform(post("/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new Person(json.get("user").get("id").asLong(), body.get("email").toString(),
                json.get("accessToken").asText(), cookieOf(result));
    }

    private ResultActions forgot(String email) throws Exception {
        return mockMvc.perform(post("/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email))));
    }

    private ResultActions reset(String token, String newPassword) throws Exception {
        return mockMvc.perform(post("/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("token", token, "newPassword", newPassword))));
    }

    private ResultActions change(String accessToken, String current, String newPassword) throws Exception {
        return mockMvc.perform(post("/auth/change-password").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .content(body(current, newPassword)));
    }

    private String body(String current, String newPassword) {
        return objectMapper.writeValueAsString(Map.of("currentPassword", current, "newPassword", newPassword));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    private String loginCookie(String email, String password) throws Exception {
        return cookieOf(login(email, password).andExpect(status().isOk()).andReturn());
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/auth/refresh").cookie(new Cookie("refresh_token", refreshToken)));
    }

    private ResultActions apiMe(String accessToken) throws Exception {
        return mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    private String accessTokenOf(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private static String cookieOf(MvcResult result) {
        String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        return cookie.substring("refresh_token=".length(), cookie.indexOf(';'));
    }

    private String lastEventType(long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT event_type FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ? ORDER BY id DESC LIMIT 1",
                String.class, Long.toString(userId));
    }
}

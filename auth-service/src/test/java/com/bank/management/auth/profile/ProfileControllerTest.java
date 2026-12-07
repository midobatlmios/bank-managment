package com.bank.management.auth.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.jwt.AccessTokenSubject;
import com.bank.management.auth.jwt.JwtProperties;
import com.bank.management.auth.jwt.JwtService;
import com.bank.management.auth.jwt.RsaKeys;
import com.bank.management.auth.test.TestClock;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 3.6: auth-service checks its own access tokens on {@code /api/**}, and the profile
 * endpoints. Every token here is a real RS256 token: from signup/login, or made by
 * {@link JwtService} (with a pinned clock, or another key) to test the refusals.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProfileControllerTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(900_000);
    private static final String PASSWORD = "Correct-Horse-7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private TestClock clock;

    // ---------------------------------------------------------------- the token check

    @Test
    void validTokenReadsOwnProfile() throws Exception {
        Customer customer = signup();

        me(customer.token())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(customer.id()))
                .andExpect(jsonPath("$.email").value(customer.email()))
                .andExpect(jsonPath("$.firstName").value("Amina"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.kycStatus").value("PENDING"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                // Masked: the last 2 characters only.
                .andExpect(jsonPath("$.nationalId").value("******" + customer.nationalId().substring(6)))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void noTokenIs401WithTheStandardBody() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/users/me"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void garbageTokenIs401() throws Exception {
        me("not.a.jwt").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** A perfectly formed token, signed by someone else's key: the signature check refuses it. */
    @Test
    void tokenSignedByAnotherKeyIs401() throws Exception {
        Customer customer = signup();
        RSAKey attackerKey = RsaKeys.generate();
        JwtService forger = new JwtService(
                new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(attackerKey))),
                attackerKey,
                new JwtProperties(null, Duration.ofMinutes(10), true),
                Clock.systemUTC());
        String forged = forger.issueAccessToken(
                new AccessTokenSubject(customer.id(), customer.email(), Set.of("ADMIN"), false)).value();

        me(forged).andExpect(status().isUnauthorized());
    }

    /** Changing one character of the payload breaks the signature. */
    @Test
    void tamperedTokenIs401() throws Exception {
        String token = signup().token();
        String[] parts = token.split("\\.");
        char last = parts[1].charAt(parts[1].length() - 1);
        parts[1] = parts[1].substring(0, parts[1].length() - 1) + (last == 'A' ? 'B' : 'A');

        me(String.join(".", parts)).andExpect(status().isUnauthorized());
    }

    /** Expired gets its own code, so the frontend knows to call /auth/refresh (§15). */
    @Test
    void expiredTokenIs401TokenExpired() throws Exception {
        Customer customer = signup();
        // Issued 20 minutes ago: 10 minutes of life, plus Spring's 60 s clock-skew allowance, are over.
        clock.pinAt(Instant.now().minus(Duration.ofMinutes(20)));
        String expired = jwtService.issueAccessToken(
                new AccessTokenSubject(customer.id(), customer.email(), Set.of("CUSTOMER"), false)).value();
        clock.reset();

        me(expired).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }

    /**
     * A temporary password: the token from login is valid but carries {@code pwdChange}, so the
     * shared converter gives it no roles and every {@code /api} endpoint answers 403.
     */
    @Test
    void passwordChangeTokenIsForbiddenOnTheApi() throws Exception {
        Customer customer = signup();
        jdbcTemplate.update("UPDATE users SET must_change_password = TRUE WHERE id = ?", customer.id());
        String limited = login(customer.email());

        me(limited)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mockMvc.perform(put("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + limited)
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(update(customer))))
                .andExpect(status().isForbidden());
    }

    /** A valid token for a user that doesn't exist (any more): 404, not a 500. */
    @Test
    void tokenForUnknownUserIs404() throws Exception {
        String token = jwtService.issueAccessToken(
                new AccessTokenSubject(987_654_321L, "ghost@example.com", Set.of("CUSTOMER"), false)).value();

        me(token).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- PUT /api/users/me

    @Test
    void updateChangesTheProfileAndWritesUserUpdated() throws Exception {
        Customer customer = signup();
        Map<String, Object> body = update(customer);
        body.put("firstName", "Yasmine");
        body.put("phone", newPhone());
        body.put("language", "EN");

        updateMe(customer.token(), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Yasmine"))
                .andExpect(jsonPath("$.phone").value(body.get("phone")))
                .andExpect(jsonPath("$.language").value("EN"));

        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", customer.id());
        assertThat(row.get("first_name")).isEqualTo("Yasmine");
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(1L);

        JsonNode event = lastEvent(customer.id());
        assertThat(event.get("eventType").asText()).isEqualTo("user.updated");
        assertThat(event.get("aggregateVersion").asLong()).isEqualTo(1L);
        assertThat(event.get("payload").get("firstName").asText()).isEqualTo("Yasmine");
        assertThat(event.get("payload").get("language").asText()).isEqualTo("EN");
    }

    /** Sending the profile back unchanged is not an update: no new version, no event. */
    @Test
    void sameValuesChangeNothingAndSendNoEvent() throws Exception {
        Customer customer = signup();

        updateMe(customer.token(), update(customer)).andExpect(status().isOk());

        assertThat(eventCount(customer.id(), "user.updated")).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT version FROM users WHERE id = ?", Long.class, customer.id()))
                .isZero();
    }

    @Test
    void afterKycVerificationNameAndBirthDateAreFrozen() throws Exception {
        Customer customer = signup();
        jdbcTemplate.update("UPDATE users SET kyc_status = 'VERIFIED' WHERE id = ?", customer.id());

        Map<String, Object> newName = update(customer);
        newName.put("lastName", "Alaoui");
        updateMe(customer.token(), newName)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));

        Map<String, Object> newBirthDate = update(customer);
        newBirthDate.put("dateOfBirth", "1990-01-01");
        updateMe(customer.token(), newBirthDate).andExpect(status().isConflict());

        // Phone and language are still free to change.
        Map<String, Object> contact = update(customer);
        contact.put("phone", newPhone());
        contact.put("language", "EN");
        updateMe(customer.token(), contact).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT last_name FROM users WHERE id = ?", String.class, customer.id()))
                .isEqualTo("Benali");
    }

    @Test
    void beforeVerificationNameCanChange() throws Exception {
        Customer customer = signup();
        Map<String, Object> body = update(customer);
        body.put("lastName", "Alaoui");
        body.put("dateOfBirth", "1990-01-01");

        updateMe(customer.token(), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastName").value("Alaoui"))
                .andExpect(jsonPath("$.dateOfBirth").value("1990-01-01"));
    }

    @Test
    void phoneOfAnotherUserIs409() throws Exception {
        Customer first = signup();
        Customer second = signup();
        Map<String, Object> body = update(second);
        body.put("phone", first.phone());

        updateMe(second.token(), body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE"))
                .andExpect(jsonPath("$.errors[0].field").value("phone"));
    }

    @Test
    void invalidValuesAre400() throws Exception {
        Customer customer = signup();
        Map<String, Object> badPhone = update(customer);
        badPhone.put("phone", "0612345678");
        Map<String, Object> tooYoung = update(customer);
        tooYoung.put("dateOfBirth", java.time.LocalDate.now().minusYears(10).toString());
        Map<String, Object> noLanguage = update(customer);
        noLanguage.remove("language");

        for (var entry : Map.of("phone", badPhone, "dateOfBirth", tooYoung, "language", noLanguage).entrySet()) {
            updateMe(customer.token(), entry.getValue())
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value(entry.getKey()));
        }
    }

    // ---------------------------------------------------------------- helpers

    private record Customer(long id, String email, String phone, String nationalId, String token) {
    }

    private Customer signup() throws Exception {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "profile" + n + "@example.com");
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", "+2128" + String.format("%08d", n));
        body.put("nationalId", "GH" + String.format("%06d", n));
        body.put("dateOfBirth", "1995-04-12");
        String response = mockMvc.perform(post("/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(response);
        return new Customer(
                json.get("user").get("id").asLong(),
                body.get("email").toString(),
                body.get("phone").toString(),
                body.get("nationalId").toString(),
                json.get("accessToken").asText());
    }

    private String login(String email) throws Exception {
        String response = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("accessToken").asText();
    }

    private static Map<String, Object> update(Customer customer) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("dateOfBirth", "1995-04-12");
        body.put("phone", customer.phone());
        body.put("language", "FR");
        return body;
    }

    private static String newPhone() {
        return "+2128" + String.format("%08d", SEQUENCE.incrementAndGet());
    }

    private ResultActions me(String token) throws Exception {
        return mockMvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions updateMe(String token, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private JsonNode lastEvent(long userId) {
        String payload = jdbcTemplate.queryForObject(
                "SELECT payload FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ? ORDER BY id DESC LIMIT 1",
                String.class, Long.toString(userId));
        return objectMapper.readTree(payload);
    }

    private int eventCount(long userId, String eventType) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ? AND event_type = ?",
                Integer.class, Long.toString(userId), eventType);
    }
}

package com.bank.management.auth.signup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.crypto.NationalIdCipher;
import com.nimbusds.jwt.SignedJWT;
import java.time.LocalDate;
import java.time.ZoneId;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 3.3: {@code POST /auth/signup}. Requests really commit (like a real signup), so every test
 * makes its own unique email, phone and national ID and looks up only its own rows.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SignupControllerTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(100_000);
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Africa/Casablanca"));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private NationalIdCipher nationalIdCipher;

    // ---------------------------------------------------------------- success

    @Test
    void createsACustomerWithPendingKyc() throws Exception {
        Map<String, Object> body = validBody();
        // Mixed case is stored in lower case: Amina@Example.com and amina@example.com are one address.
        body.put("email", "Amina." + SEQUENCE.incrementAndGet() + "@Example.COM");
        String expectedEmail = body.get("email").toString().toLowerCase();

        String response = signup(body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.email").value(expectedEmail))
                .andExpect(jsonPath("$.user.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.user.kycStatus").value("PENDING"))
                .andExpect(jsonPath("$.user.language").value("EN"))
                .andExpect(jsonPath("$.user.mustChangePassword").value(false))
                // Logged in straight away: the refresh cookie is set, like after a login (task 3.4).
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.startsWith("refresh_token="),
                                org.hamcrest.Matchers.containsString("HttpOnly"),
                                org.hamcrest.Matchers.containsString("SameSite=Strict"),
                                org.hamcrest.Matchers.containsString("Path=/auth"))))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(response);
        long userId = json.get("user").get("id").asLong();

        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT * FROM users WHERE id = ?", userId);
        assertThat(row.get("email")).isEqualTo(expectedEmail);
        assertThat(row.get("role")).isEqualTo("CUSTOMER");
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("kyc_status")).isEqualTo("PENDING");
        assertThat(row.get("must_change_password")).isEqualTo(false);
        assertThat(row.get("first_name")).isEqualTo("Amina");

        // BCrypt with strength 12: the hash says so ("$2a$12$"), and it matches the password.
        String hash = (String) row.get("password_hash");
        assertThat(hash).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches(body.get("password").toString(), hash)).isTrue();

        // National ID: encrypted (readable back, normalized), and its fingerprint stored.
        String nationalId = body.get("nationalId").toString();
        assertThat(nationalIdCipher.decrypt((byte[]) row.get("national_id_enc"))).isEqualTo(nationalId.toUpperCase());
        assertThat((byte[]) row.get("national_id_hmac")).isEqualTo(nationalIdCipher.fingerprint(nationalId));

        // The access token is for this user.
        SignedJWT token = SignedJWT.parse(json.get("accessToken").asText());
        assertThat(token.getJWTClaimsSet().getSubject()).isEqualTo(Long.toString(userId));
        assertThat(token.getJWTClaimsSet().getStringListClaim("roles")).containsExactly("CUSTOMER");
    }

    @Test
    void writesUserRegisteredToTheOutbox() throws Exception {
        long userId = userIdOf(signup(validBody()).andExpect(status().isCreated()));

        Map<String, Object> outbox = jdbcTemplate.queryForMap(
                "SELECT * FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ?",
                Long.toString(userId));
        assertThat(outbox.get("event_type")).isEqualTo("user.registered");
        assertThat(outbox.get("status")).isEqualTo("PENDING");

        JsonNode payload = objectMapper.readTree(outbox.get("payload").toString()).get("payload");
        assertThat(payload.get("userId").asLong()).isEqualTo(userId);
        assertThat(payload.get("role").asText()).isEqualTo("CUSTOMER");
        assertThat(payload.get("language").asText()).isEqualTo("EN");
        assertThat(payload.has("nationalId")).isFalse();
        assertThat(payload.has("phone")).isFalse();
    }

    @Test
    void languageDefaultsToFrench() throws Exception {
        Map<String, Object> body = validBody();
        body.remove("language");

        signup(body).andExpect(status().isCreated()).andExpect(jsonPath("$.user.language").value("FR"));
    }

    /** The answer never carries secrets: no password, hash or national ID. */
    @Test
    void responseHasNoSecrets() throws Exception {
        Map<String, Object> body = validBody();
        String response = signup(body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        assertThat(response)
                .doesNotContain(body.get("password").toString())
                .doesNotContain(body.get("nationalId").toString())
                .doesNotContain("passwordHash")
                .doesNotContain("$2a$");
    }

    // ---------------------------------------------------------------- validation (§7)

    /** One bad value per rule; each must give 400 VALIDATION_FAILED naming the field. */
    static Stream<Arguments> invalidFields() {
        String under18 = TODAY.minusYears(18).plusDays(1).toString();
        return Stream.of(
                Arguments.of("email", null),
                Arguments.of("email", ""),
                Arguments.of("email", "not-an-email"),
                Arguments.of("email", "a".repeat(140) + "@example.com"), // 152 > 150
                Arguments.of("password", null),
                Arguments.of("password", "Short1aA"),                      // < 10
                Arguments.of("password", "alllowercase1"),                 // no upper case
                Arguments.of("password", "ALLUPPERCASE1"),                 // no lower case
                Arguments.of("password", "NoDigitsHere"),                  // no digit
                Arguments.of("password", "Aa1" + "x".repeat(70)),          // 73 > 72 (BCrypt limit)
                Arguments.of("password", "Aa1" + "é".repeat(35)),    // 38 chars but 73 bytes (é = 2)
                Arguments.of("firstName", null),
                Arguments.of("firstName", "A"),
                Arguments.of("firstName", "A".repeat(51)),
                Arguments.of("lastName", null),
                Arguments.of("lastName", "B"),
                Arguments.of("lastName", "B".repeat(51)),
                Arguments.of("phone", null),
                Arguments.of("phone", "0612345678"),                       // no +country code
                Arguments.of("phone", "+0612345678"),                      // country code can't start with 0
                Arguments.of("phone", "+2126123456789012"),                // 16 digits > 15
                Arguments.of("nationalId", null),
                Arguments.of("nationalId", "AB123"),                       // 5 < 6
                Arguments.of("nationalId", "AB12345678901"),               // 13 > 12
                Arguments.of("nationalId", "AB-12345"),                    // not alphanumeric
                Arguments.of("dateOfBirth", null),
                Arguments.of("dateOfBirth", under18),                      // 18 tomorrow
                Arguments.of("dateOfBirth", TODAY.plusDays(1).toString()), // future
                Arguments.of("dateOfBirth", "15/04/1995"),                 // wrong format
                Arguments.of("language", "DE"));                           // only FR or EN
    }

    @ParameterizedTest(name = "{0} = {1}")
    @MethodSource("invalidFields")
    void rejectsInvalidField(String field, String value) throws Exception {
        Map<String, Object> body = validBody();
        if (value == null) {
            body.remove(field);
        } else {
            body.put(field, value);
        }
        int usersBefore = countUsers();

        signup(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.hasItem(field)));

        assertThat(countUsers()).isEqualTo(usersBefore);
    }

    @Test
    void exactlyEighteenTodayIsAccepted() throws Exception {
        Map<String, Object> body = validBody();
        body.put("dateOfBirth", TODAY.minusYears(18).toString());

        signup(body).andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- duplicates → 409

    @Test
    void duplicateEmailIsRefusedEvenInAnotherCase() throws Exception {
        Map<String, Object> first = validBody();
        signup(first).andExpect(status().isCreated());

        Map<String, Object> second = validBody();
        second.put("email", first.get("email").toString().toUpperCase());

        expectDuplicate(second, "email");
    }

    @Test
    void duplicatePhoneIsRefused() throws Exception {
        Map<String, Object> first = validBody();
        signup(first).andExpect(status().isCreated());

        Map<String, Object> second = validBody();
        second.put("phone", first.get("phone"));

        expectDuplicate(second, "phone");
    }

    /** Same ID typed in lower case: the fingerprint is computed on the normalized ID, so it still collides. */
    @Test
    void duplicateNationalIdIsRefusedEvenInAnotherCase() throws Exception {
        Map<String, Object> first = validBody();
        signup(first).andExpect(status().isCreated());

        Map<String, Object> second = validBody();
        second.put("nationalId", first.get("nationalId").toString().toLowerCase());

        expectDuplicate(second, "nationalId");
    }

    /**
     * The race: 8 signups with the same email at the same moment. They can all pass the
     * {@code existsByEmail} check; the UNIQUE index lets exactly one in, and the others must get
     * the same clean 409, never a 500.
     */
    @Test
    void racingSignupsWithTheSameEmailCreateExactlyOneUser() throws Exception {
        String email = "race." + SEQUENCE.incrementAndGet() + "@example.com";
        int threads = 8;
        List<Map<String, Object>> bodies = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Map<String, Object> body = validBody();
            body.put("email", email); // only the email collides
            bodies.add(body);
        }

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (Map<String, Object> body : bodies) {
                results.add(pool.submit(() -> {
                    start.await();
                    return signup(body).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            Map<Integer, Integer> statuses = new HashMap<>();
            for (Future<Integer> result : results) {
                statuses.merge(result.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            }

            assertThat(statuses).isEqualTo(Map.of(201, 1, 409, threads - 1));
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email))
                    .isOne();
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------------------------------------------------------- helpers

    private void expectDuplicate(Map<String, Object> body, String field) throws Exception {
        int usersBefore = countUsers();
        int outboxBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class);

        signup(body)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE"))
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertThat(countUsers()).isEqualTo(usersBefore);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class))
                .isEqualTo(outboxBefore);
    }

    private ResultActions signup(Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private long userIdOf(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString())
                .get("user").get("id").asLong();
    }

    private int countUsers() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
    }

    /** A valid request with values nobody else in this run uses. */
    private static Map<String, Object> validBody() {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "user" + n + "@example.com");
        body.put("password", "Correct-Horse-7");
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", "+2126" + String.format("%08d", n));
        body.put("nationalId", "AB" + String.format("%06d", n));
        body.put("dateOfBirth", "1995-04-12");
        body.put("language", "EN");
        return body;
    }
}

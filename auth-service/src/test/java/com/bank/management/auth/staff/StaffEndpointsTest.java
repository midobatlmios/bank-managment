package com.bank.management.auth.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.jwt.AccessTokenSubject;
import com.bank.management.auth.jwt.JwtService;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.util.LinkedHashMap;
import java.util.List;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 3.7: staff endpoints (§7). Real users in the database, real RS256 tokens for them.
 * Every test makes its own users; nothing assumes the tables are empty.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StaffEndpointsTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(1_100_000);
    private static final String PASSWORD = "Correct-Horse-7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    // ================================================================ who may call what

    @Test
    void customerCannotUseStaffEndpoints() throws Exception {
        Person customer = customer();
        Person other = customer();

        call(get("/api/users/" + other.id()), customer).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        call(post("/api/users/search").content("{}"), customer).andExpect(status().isForbidden());
        call(put("/api/users/" + other.id() + "/kyc").content(kyc("VERIFIED", null)), customer)
                .andExpect(status().isForbidden());
    }

    @Test
    void employeeCannotUseAdminEndpoints() throws Exception {
        Person employee = staff("EMPLOYEE");
        Person target = customer();

        call(put("/api/users/" + target.id() + "/role").content("{\"role\":\"ADMIN\"}"), employee)
                .andExpect(status().isForbidden());
        call(put("/api/users/" + target.id() + "/lock"), employee).andExpect(status().isForbidden());
        call(put("/api/users/" + target.id() + "/unlock"), employee).andExpect(status().isForbidden());
        call(post("/api/staff").content(staffBody("EMPLOYEE")), employee).andExpect(status().isForbidden());
    }

    /** The role check runs before the body is read: wrong role + broken body is still 403. */
    @Test
    void wrongRoleWithBrokenBodyIsStill403() throws Exception {
        call(post("/api/staff").content("{not json"), staff("EMPLOYEE")).andExpect(status().isForbidden());
    }

    @Test
    void noTokenIs401() throws Exception {
        mockMvc.perform(get("/api/users/1")).andExpect(status().isUnauthorized());
    }

    // ================================================================ view and search

    @Test
    void employeeViewsAUserWithAMaskedNationalId() throws Exception {
        Person target = customer();

        call(get("/api/users/" + target.id()), staff("EMPLOYEE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(target.email()))
                .andExpect(jsonPath("$.nationalId").value(masked(target.nationalId())))
                .andExpect(jsonPath("$.failedLoginAttempts").value(0))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void unknownUserIs404() throws Exception {
        call(get("/api/users/987654321"), staff("EMPLOYEE")).andExpect(status().isNotFound());
    }

    @Test
    void searchFindsByPartOfANameAndFilters() throws Exception {
        String unusual = "Zyx" + SEQUENCE.incrementAndGet();
        Person target = customerNamed(unusual);
        customer(); // someone else, not matching

        String body = objectMapper.writeValueAsString(Map.of("query", unusual.toLowerCase(), "role", "CUSTOMER"));
        call(post("/api/users/search").content(body), staff("EMPLOYEE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(target.id()))
                .andExpect(jsonPath("$.content[0].nationalId").doesNotExist())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20));
    }

    /** "%" typed by staff means the character "%", not "anything". */
    @Test
    void searchTreatsWildcardsAsText() throws Exception {
        customer();

        call(post("/api/users/search").content("{\"query\":\"%%\"}"), staff("EMPLOYEE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void searchRefusesUnknownSortField() throws Exception {
        call(post("/api/users/search").content("{\"sortBy\":\"password_hash\"}"), staff("EMPLOYEE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("sortBy"));
    }

    // ================================================================ KYC

    @Test
    void verifyingRecordsTheReviewerAuditAndEvent() throws Exception {
        Person employee = staff("EMPLOYEE");
        Person target = customer();

        call(put("/api/users/" + target.id() + "/kyc").content(kyc("VERIFIED", null)), employee)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kycStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.kycReviewedBy").value(employee.id()));

        Map<String, Object> audit = lastAudit(target.id());
        assertThat(audit.get("action")).isEqualTo("KYC_DECISION");
        assertThat(((Number) audit.get("actor_id")).longValue()).isEqualTo(employee.id());
        assertThat(audit.get("actor_role")).isEqualTo("EMPLOYEE");

        JsonNode event = lastEvent(target.id());
        assertThat(event.get("eventType").asText()).isEqualTo("user.kyc-changed");
        assertThat(event.get("payload").get("kycStatus").asText()).isEqualTo("VERIFIED");
    }

    @Test
    void rejectingNeedsANote() throws Exception {
        Person employee = staff("EMPLOYEE");
        Person target = customer();

        call(put("/api/users/" + target.id() + "/kyc").content(kyc("REJECTED", "  ")), employee)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("note"));

        call(put("/api/users/" + target.id() + "/kyc").content(kyc("REJECTED", "The ID photo is blurry")), employee)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kycStatus").value("REJECTED"))
                .andExpect(jsonPath("$.kycNote").value("The ID photo is blurry"));
        assertThat(lastEvent(target.id()).get("payload").get("note").asText()).isEqualTo("The ID photo is blurry");
    }

    @Test
    void kycRules() throws Exception {
        Person employee = staff("EMPLOYEE");
        Person target = customer();

        // PENDING is not a decision.
        call(put("/api/users/" + target.id() + "/kyc").content(kyc("PENDING", null)), employee)
                .andExpect(status().isBadRequest());
        // A rejected customer can be verified later (new documents)...
        call(put("/api/users/" + target.id() + "/kyc").content(kyc("REJECTED", "Expired ID")), employee)
                .andExpect(status().isOk());
        call(put("/api/users/" + target.id() + "/kyc").content(kyc("VERIFIED", null)), employee)
                .andExpect(status().isOk());
        // ...but VERIFIED is final.
        call(put("/api/users/" + target.id() + "/kyc").content(kyc("REJECTED", "Changed my mind")), employee)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE"));
        // Staff have no KYC.
        call(put("/api/users/" + staff("EMPLOYEE").id() + "/kyc").content(kyc("VERIFIED", null)), employee)
                .andExpect(status().isConflict());
    }

    // ================================================================ role

    @Test
    void adminChangesARoleWithAnAuditRow() throws Exception {
        Person admin = staff("ADMIN");
        Person target = customer();

        call(put("/api/users/" + target.id() + "/role").content("{\"role\":\"EMPLOYEE\"}"), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("EMPLOYEE"));

        Map<String, Object> audit = lastAudit(target.id());
        assertThat(audit.get("action")).isEqualTo("ROLE_CHANGE");
        assertThat(objectMapper.readTree(audit.get("details").toString()).get("from").asText()).isEqualTo("CUSTOMER");
    }

    @Test
    void noRoleChangeOnYourself() throws Exception {
        Person admin = staff("ADMIN");

        call(put("/api/users/" + admin.id() + "/role").content("{\"role\":\"CUSTOMER\"}"), admin)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(role(admin.id())).isEqualTo("ADMIN");
    }

    @Test
    void sameRoleIs409() throws Exception {
        call(put("/api/users/" + customer().id() + "/role").content("{\"role\":\"CUSTOMER\"}"), staff("ADMIN"))
                .andExpect(status().isConflict());
    }

    // ================================================================ lock / unlock

    @Test
    void lockEndsAllSessionsAndBlocksLogin() throws Exception {
        Person admin = staff("ADMIN");
        Person target = customer();
        String refreshToken = target.refreshToken();

        call(put("/api/users/" + target.id() + "/lock"), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL", Integer.class, target.id()))
                .isZero();
        mockMvc.perform(post("/auth/refresh").cookie(new Cookie("refresh_token", refreshToken)))
                .andExpect(status().isUnauthorized());
        login(target.email()).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_LOCKED"));

        assertThat(lastAudit(target.id()).get("action")).isEqualTo("USER_LOCK");
        JsonNode event = lastEvent(target.id());
        assertThat(event.get("eventType").asText()).isEqualTo("user.status-changed");
        assertThat(event.get("payload").get("newStatus").asText()).isEqualTo("LOCKED");
    }

    @Test
    void unlockLetsTheUserBackIn() throws Exception {
        Person admin = staff("ADMIN");
        Person target = customer();
        call(put("/api/users/" + target.id() + "/lock"), admin).andExpect(status().isOk());

        call(put("/api/users/" + target.id() + "/unlock"), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        login(target.email()).andExpect(status().isOk());
        assertThat(lastEvent(target.id()).get("payload").get("oldStatus").asText()).isEqualTo("LOCKED");
    }

    /** Support can also end a wrong-password lockout. The status was ACTIVE all along: no status event. */
    @Test
    void unlockEndsAWrongPasswordLockout() throws Exception {
        Person admin = staff("ADMIN");
        Person target = customer();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("email", target.email(), "password", "Wrong-Horse-7"))));
        }
        login(target.email()).andExpect(status().isForbidden());
        int eventsBefore = eventCount(target.id(), "user.status-changed");

        call(put("/api/users/" + target.id() + "/unlock"), admin).andExpect(status().isOk());

        login(target.email()).andExpect(status().isOk());
        assertThat(eventCount(target.id(), "user.status-changed")).isEqualTo(eventsBefore);
    }

    @Test
    void lockRules() throws Exception {
        Person admin = staff("ADMIN");
        Person target = customer();

        call(put("/api/users/" + admin.id() + "/lock"), admin).andExpect(status().isForbidden());
        call(put("/api/users/" + target.id() + "/unlock"), admin)
                .andExpect(status().isConflict()); // nothing to unlock
        call(put("/api/users/" + target.id() + "/lock"), admin).andExpect(status().isOk());
        call(put("/api/users/" + target.id() + "/lock"), admin).andExpect(status().isConflict()); // already locked
    }

    // ================================================================ staff creation

    @Test
    void adminCreatesAnEmployeeWithATemporaryPassword() throws Exception {
        Person admin = staff("ADMIN");

        String response = call(post("/api/staff").content(staffBody("EMPLOYEE")), admin)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.role").value("EMPLOYEE"))
                .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = objectMapper.readTree(response);
        long id = json.get("user").get("id").asLong();
        String temporaryPassword = json.get("temporaryPassword").asText();

        assertThat(temporaryPassword).hasSize(16).matches(".*\\p{Lu}.*").matches(".*\\p{Ll}.*").matches(".*\\d.*");
        assertThat(lastAudit(id).get("action")).isEqualTo("STAFF_CREATED");
        assertThat(lastEvent(id).get("eventType").asText()).isEqualTo("user.registered");
    }

    /**
     * Task 3.7 "done when": a new staff member can do nothing but change their password. Their
     * login works, but the token carries pwdChange, so every /api endpoint answers 403.
     * (The change-password endpoint itself comes in task 3.8.)
     */
    @Test
    void newStaffCanDoNothingUntilThePasswordIsChanged() throws Exception {
        Person admin = staff("ADMIN");
        String body = staffBody("EMPLOYEE");
        String email = objectMapper.readTree(body).get("email").asText();
        String temporaryPassword = objectMapper.readTree(
                call(post("/api/staff").content(body), admin).andReturn().getResponse().getContentAsString())
                .get("temporaryPassword").asText();
        Person customer = customer();

        MvcResult login = mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", temporaryPassword))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.mustChangePassword").value(true))
                .andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString()).get("accessToken").asText();
        assertThat(SignedJWT.parse(token).getJWTClaimsSet().getBooleanClaim("pwdChange")).isTrue();

        for (MockHttpServletRequestBuilder request : List.of(
                get("/api/users/me"),
                get("/api/users/" + customer.id()),
                post("/api/users/search").content("{}"),
                put("/api/users/" + customer.id() + "/kyc").content(kyc("VERIFIED", null)))) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void staffCreationRules() throws Exception {
        Person admin = staff("ADMIN");

        call(post("/api/staff").content(staffBody("CUSTOMER")), admin)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("role"));

        Map<String, Object> duplicate = objectMapper.readValue(staffBody("EMPLOYEE"), Map.class);
        duplicate.put("email", customer().email().toUpperCase());
        call(post("/api/staff").content(objectMapper.writeValueAsString(duplicate)), admin)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE"))
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    // ================================================================ helpers

    private record Person(long id, String email, String nationalId, String refreshToken, String token) {
    }

    private Person customer() throws Exception {
        return customerNamed("Benali");
    }

    private Person customerNamed(String lastName) throws Exception {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "staffit" + n + "@example.com");
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", lastName);
        body.put("phone", "+2129" + String.format("%08d", n));
        body.put("nationalId", "JK" + String.format("%06d", n));
        body.put("dateOfBirth", "1995-04-12");
        MvcResult result = mockMvc.perform(post("/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        return new Person(
                json.get("user").get("id").asLong(),
                body.get("email").toString(),
                body.get("nationalId").toString(),
                cookie.substring("refresh_token=".length(), cookie.indexOf(';')),
                json.get("accessToken").asText());
    }

    /** A staff member with a normal (non-temporary) password, and a real token for their role. */
    private Person staff(String role) throws Exception {
        Person person = customer();
        jdbcTemplate.update("UPDATE users SET role = ? WHERE id = ?", role, person.id());
        String token = jwtService.issueAccessToken(
                new AccessTokenSubject(person.id(), person.email(), Set.of(role), false)).value();
        return new Person(person.id(), person.email(), person.nationalId(), person.refreshToken(), token);
    }

    private ResultActions call(MockHttpServletRequestBuilder request, Person caller) throws Exception {
        return mockMvc.perform(request
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + caller.token()));
    }

    private ResultActions login(String email) throws Exception {
        return mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD))));
    }

    private String kyc(String decision, String note) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("decision", decision);
        if (note != null) {
            body.put("note", note);
        }
        return objectMapper.writeValueAsString(body);
    }

    private String staffBody(String role) {
        int n = SEQUENCE.incrementAndGet();
        return objectMapper.writeValueAsString(Map.of(
                "email", "colleague" + n + "@bank.example",
                "firstName", "Karim",
                "lastName", "Idrissi",
                "role", role));
    }

    /** All but the last 2 characters hidden, whatever the length. */
    private static String masked(String nationalId) {
        return "*".repeat(nationalId.length() - 2) + nationalId.substring(nationalId.length() - 2);
    }

    private String role(long userId) {
        return jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, userId);
    }

    private Map<String, Object> lastAudit(long userId) {
        return jdbcTemplate.queryForMap(
                "SELECT * FROM audit_log WHERE target_type = 'USER' AND target_id = ? ORDER BY id DESC LIMIT 1",
                Long.toString(userId));
    }

    private JsonNode lastEvent(long userId) {
        return objectMapper.readTree(jdbcTemplate.queryForObject(
                "SELECT payload FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ? ORDER BY id DESC LIMIT 1",
                String.class, Long.toString(userId)));
    }

    private int eventCount(long userId, String type) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE aggregate_type = 'user' AND aggregate_id = ? AND event_type = ?",
                Integer.class, Long.toString(userId), type);
    }
}

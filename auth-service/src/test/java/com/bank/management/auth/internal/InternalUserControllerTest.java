package com.bank.management.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.jwt.AccessTokenSubject;
import com.bank.management.auth.jwt.JwtService;
import com.bank.management.auth.user.Language;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.web.security.ServiceKeyFilter;
import com.bank.management.common.web.security.ServiceKeyProperties;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Task 3.9: the user summary for other services, behind a service key (DESIGN §6.2, §7). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InternalUserControllerTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(700_000);
    private static final String LEDGER = "ledger-service";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ServiceKeyProperties serviceKeys;

    @Test
    void rightKeyReadsTheSummaryAndNothingMore() throws Exception {
        long id = newCustomer();

        String body = summary(id, LEDGER, ledgerKey())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.displayName").value("Yassine A."))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.kycStatus").value("PENDING"))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(body);
        assertThat(json.size()).as("only the four agreed fields: %s", body).isEqualTo(4);
    }

    @Test
    void showsTheCurrentStatusAndKyc() throws Exception {
        long id = newCustomer();
        jdbcTemplate.update("UPDATE users SET status = 'LOCKED', kyc_status = 'VERIFIED' WHERE id = ?", id);

        summary(id, LEDGER, ledgerKey())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LOCKED"))
                .andExpect(jsonPath("$.kycStatus").value("VERIFIED"));
    }

    @Test
    void unknownUserIs404() throws Exception {
        summary(999_999_999, LEDGER, ledgerKey())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void wrongKeyIs401WithTheStandardBody() throws Exception {
        long id = newCustomer();

        summary(id, LEDGER, "wrong-key")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/internal/users/" + id + "/summary"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    void wrongCallerIs401() throws Exception {
        summary(newCustomer(), "fraud-service", ledgerKey()).andExpect(status().isUnauthorized());
    }

    @Test
    void noHeadersIs401() throws Exception {
        mockMvc.perform(get("/internal/users/{id}/summary", newCustomer())).andExpect(status().isUnauthorized());
    }

    /** Internal means services only: even an admin's valid token opens nothing here. */
    @Test
    void adminAccessTokenIs401() throws Exception {
        long id = newCustomer();
        String token = jwtService.issueAccessToken(
                new AccessTokenSubject(id, "admin@example.com", Set.of("ADMIN"), false)).value();

        mockMvc.perform(get("/internal/users/{id}/summary", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    /** And the other way round: the ledger's key is not a login for the normal API. */
    @Test
    void serviceKeyDoesNotOpenTheApi() throws Exception {
        mockMvc.perform(get("/api/users/{id}", newCustomer())
                        .header(ServiceKeyFilter.SERVICE_NAME_HEADER, LEDGER)
                        .header(ServiceKeyFilter.SERVICE_KEY_HEADER, ledgerKey()))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions summary(long id, String name, String key) throws Exception {
        return mockMvc.perform(get("/internal/users/{id}/summary", id)
                .header(ServiceKeyFilter.SERVICE_NAME_HEADER, name)
                .header(ServiceKeyFilter.SERVICE_KEY_HEADER, key));
    }

    private String ledgerKey() {
        return serviceKeys.callers().get(LEDGER).key();
    }

    private long newCustomer() {
        int n = SEQUENCE.incrementAndGet();
        byte[] hmac = new byte[32];
        ByteBuffer.wrap(hmac).putInt(n);
        return userRepository.save(User.newCustomer(
                "Yassine", "Alami", "summary" + n + "@example.com", "not-a-real-hash",
                "+2127" + String.format("%08d", n), new byte[] {1}, hmac,
                LocalDate.of(1995, 4, 12), Language.FR, Instant.now())).getId();
    }
}

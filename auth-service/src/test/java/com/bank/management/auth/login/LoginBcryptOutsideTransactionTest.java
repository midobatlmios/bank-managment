package com.bank.management.auth.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Task 6.10: the BCrypt check of a login runs with <b>no</b> database transaction open (DESIGN §6.4), so
 * it holds no connection; the counting afterwards still decides on the fresh row. The rest of the login
 * rules (lockout, parallel guesses counted one by one) are in {@link LoginControllerTest}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginBcryptOutsideTransactionTest {
    private static final AtomicInteger SEQUENCE = new AtomicInteger(1_500_000);
    private static final String PASSWORD = "Correct-Horse-7";

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    /** For each BCrypt check: was a transaction open on this thread while it ran? */
    private final List<Boolean> transactionOpenDuringCheck = Collections.synchronizedList(new ArrayList<>());

    /** Run once, right after the next BCrypt check, before the login counts it. Null: nothing. */
    private final AtomicReference<Runnable> afterNextCheck = new AtomicReference<>();

    @BeforeEach
    void watchTheBcryptCheck() {
        doAnswer(invocation -> {
            transactionOpenDuringCheck.add(TransactionSynchronizationManager.isActualTransactionActive());
            Object matches = invocation.callRealMethod();
            Runnable meanwhile = afterNextCheck.getAndSet(null);
            if (meanwhile != null) {
                meanwhile.run();
            }
            return matches;
        }).when(passwordEncoder).matches(anyString(), anyString());
    }

    @AfterEach
    void forget() {
        afterNextCheck.set(null);
        transactionOpenDuringCheck.clear();
    }

    @Test
    void theBcryptCheckRunsWithNoTransactionOpen() throws Exception {
        String email = newUser();

        login(email, PASSWORD).andExpect(status().isOk());
        login(email, "Wrong-Horse-7").andExpect(status().isUnauthorized());
        login("nobody" + SEQUENCE.incrementAndGet() + "@example.com", PASSWORD).andExpect(status().isUnauthorized());

        // Success, wrong password, unknown email (dummy hash): three checks, none inside a transaction.
        assertThat(transactionOpenDuringCheck).containsExactly(false, false, false);
        assertThat(failures(email)).isEqualTo(1);
    }

    @Test
    void aPasswordChangedDuringTheCheckMakesTheCheckWorthlessAndIsNotCounted() throws Exception {
        String email = newUser();
        // The owner changes the password while our BCrypt runs (any other valid hash will do).
        String otherHash = passwordEncoder.encode("Another-Horse-8");
        afterNextCheck.set(() -> jdbcTemplate.update(
                "UPDATE users SET password_hash = ? WHERE email = ?", otherHash, email));

        // The old password was right when checked, but it isn't the password any more.
        login(email, PASSWORD).andExpect(status().isUnauthorized());

        assertThat(failures(email)).isZero();
        login(email, "Another-Horse-8").andExpect(status().isOk());
    }

    private String newUser() throws Exception {
        int n = SEQUENCE.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", "bcrypt" + n + "@example.com");
        body.put("password", PASSWORD);
        body.put("firstName", "Amina");
        body.put("lastName", "Benali");
        body.put("phone", "+2128" + String.format("%08d", n));
        body.put("nationalId", "BC" + String.format("%07d", n));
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

    private int failures(String email) {
        return jdbcTemplate.queryForObject(
                "SELECT failed_login_attempts FROM users WHERE email = ?", Integer.class, email);
    }
}

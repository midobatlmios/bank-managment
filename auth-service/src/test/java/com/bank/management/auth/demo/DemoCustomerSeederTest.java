package com.bank.management.auth.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.auth.user.KycStatus;
import com.bank.management.auth.user.Language;
import com.bank.management.auth.user.Role;
import com.bank.management.auth.user.User;
import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.web.security.ServiceKeyFilter;
import com.bank.management.common.web.security.ServiceKeyProperties;
import java.time.Instant;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 6.3: the demo customers in auth-service. Five instead of 1,000, same code. The tests run in
 * order on purpose: the first one sees the service before seeding, the rest after it.
 */
@SpringBootTest(properties = {
        "banking.demo.customers=5",
        "banking.demo.password=Demo-Password-123",
        // The test decides when to seed.
        "banking.demo.seed-on-startup=false"
})
@AutoConfigureMockMvc
@ActiveProfiles({"test", "demo"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoCustomerSeederTest {
    private static final String LEDGER = "ledger-service";

    @Autowired
    private DemoCustomerSeeder seeder;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ServiceKeyProperties serviceKeys;

    @Test
    @Order(1)
    void beforeSeedingTheLedgerIsToldToWait() throws Exception {
        mockMvc.perform(get("/internal/demo/customers")
                        .header(ServiceKeyFilter.SERVICE_NAME_HEADER, LEDGER)
                        .header(ServiceKeyFilter.SERVICE_KEY_HEADER, ledgerKey()))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    @Order(2)
    void seedingCreatesVerifiedCustomersWithoutAnyEventAndOnlyOnce() {
        // The test profile turns the admin seed off: the admin who "verifies" them is made here.
        long adminId = userRepository.saveAndFlush(User.newStaff(
                "System", "Administrator", "admin-demo@bank.local", "x", Role.ADMIN, Language.EN, Instant.now())).getId();
        int outboxBefore = outboxRows();

        assertThat(seeder.seed()).isEqualTo(5);

        User first = userRepository.findByEmail("customer0001@demo.bank.local").orElseThrow();
        assertThat(first.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(first.getKycStatus()).isEqualTo(KycStatus.VERIFIED);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT kyc_reviewed_by FROM users WHERE id = ?", Long.class, first.getId())).isEqualTo(adminId);
        assertThat(userRepository.findByEmail("customer0005@demo.bank.local")).isPresent();
        assertThat(userRepository.findByEmail("customer0006@demo.bank.local")).isEmpty();
        // No user.registered: notification-service never learns their address, so a load test sends no email.
        assertThat(outboxRows()).isEqualTo(outboxBefore);

        assertThat(seeder.seed()).as("the second run finds them all").isZero();
        assertThat(seeder.isReady()).isTrue();
    }

    @Test
    @Order(3)
    void aDemoCustomerLogsInWithTheDemoPassword() throws Exception {
        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"customer0003@demo.bank.local\",\"password\":\"Demo-Password-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    @Order(4)
    void theLedgerGetsTheListWithItsServiceKeyOnly() throws Exception {
        long adminId = userRepository.findFirstByRoleOrderByIdAsc(Role.ADMIN).orElseThrow().getId();
        long firstId = userRepository.findByEmail("customer0001@demo.bank.local").orElseThrow().getId();

        mockMvc.perform(get("/internal/demo/customers")
                        .header(ServiceKeyFilter.SERVICE_NAME_HEADER, LEDGER)
                        .header(ServiceKeyFilter.SERVICE_KEY_HEADER, ledgerKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operatorUserId").value(adminId))
                .andExpect(jsonPath("$.customers.length()").value(5))
                .andExpect(jsonPath("$.customers[0].userId").value(firstId))
                .andExpect(jsonPath("$.customers[0].email").value("customer0001@demo.bank.local"));

        mockMvc.perform(get("/internal/demo/customers"))
                .andExpect(status().isUnauthorized());
    }

    private int outboxRows() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class);
    }

    private String ledgerKey() {
        return serviceKeys.callers().get(LEDGER).key();
    }
}

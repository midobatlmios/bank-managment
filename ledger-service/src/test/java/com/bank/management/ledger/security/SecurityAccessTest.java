package com.bank.management.ledger.security;

import static com.bank.management.ledger.test.MockMvcAuthSupport.asAdmin;
import static com.bank.management.ledger.test.MockMvcAuthSupport.asCustomer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.ledger.config.SecurityConfiguration;
import com.bank.management.ledger.security.LedgerSecurityExceptionHandler;
import com.bank.management.ledger.test.SecurityTestController;
import com.bank.management.ledger.test.TestJwtConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(SecurityTestController.class)
@Import({SecurityConfiguration.class, LedgerSecurityExceptionHandler.class, TestJwtConfiguration.class})
@ActiveProfiles("test")
class SecurityAccessTest {
    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void adminEndpointRejectsRequestWithoutUser() throws Exception {
        mockMvc.perform(get("/test/admin"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminEndpointRejectsCustomer() throws Exception {
        mockMvc.perform(get("/test/admin").with(asCustomer(15)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminEndpointAllowsAdmin() throws Exception {
        mockMvc.perform(get("/test/admin").with(asAdmin(1)))
                .andExpect(status().isOk())
                .andExpect(content().string("admin"));
    }
}

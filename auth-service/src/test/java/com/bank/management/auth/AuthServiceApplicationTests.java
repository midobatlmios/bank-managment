package com.bank.management.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bank.management.common.web.filter.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Task 3.1: the skeleton starts, on the right port, with the shared common-web pieces. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthServiceApplicationTests {
    @Autowired
    private MockMvc mockMvc;

    @Value("${server.port}")
    private int serverPort;

    @Test
    void runsOnPort8081() {
        assertThat(serverPort).isEqualTo(8081);
    }

    @Test
    void healthIsPublicAndUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    /** Deny by default: nothing is open until a later task opens it on purpose. */
    @Test
    void everythingElseNeedsAuthentication() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized());
    }

    /** The correlation id filter from common-web is active: an incoming id is echoed back. */
    @Test
    void echoesCorrelationId() throws Exception {
        mockMvc.perform(get("/actuator/health").header(CorrelationIdFilter.HEADER_NAME, "test-correlation-1"))
                .andExpect(header().string(CorrelationIdFilter.HEADER_NAME, "test-correlation-1"));
    }
}

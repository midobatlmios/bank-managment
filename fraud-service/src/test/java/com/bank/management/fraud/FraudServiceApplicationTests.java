package com.bank.management.fraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.bank.management.common.web.filter.CorrelationIdFilter;
import com.bank.management.common.web.outbox.OutboxPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Task 5.1: the skeleton starts, on the right port, with the shared common-web pieces. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FraudServiceApplicationTests {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @Value("${server.port}")
    private int serverPort;

    @Test
    void runsOnPort8083() {
        assertThat(serverPort).isEqualTo(8083);
    }

    @Test
    void healthIsPublicAndUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void apiDocsArePublic() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Fraud Service"));
    }

    /** Deny by default: no API exists yet, and a call without a token is refused with the standard body. */
    @Test
    void apiNeedsAToken() throws Exception {
        mockMvc.perform(get("/api/fraud/alerts"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** The pre-check is for the ledger's service key only: even an admin's token never reaches it. */
    @Test
    void internalPathsAreClosedToUserTokens() throws Exception {
        mockMvc.perform(post("/internal/fraud/check")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isUnauthorized());
    }

    /** fraud produces events, so its outbox rows must be published (DESIGN §5.4). */
    @Test
    void outboxPublisherIsOn() {
        assertThat(context.getBeansOfType(OutboxPublisher.class)).hasSize(1);
    }

    /** The correlation id filter from common-web is active: an incoming id is echoed back. */
    @Test
    void echoesCorrelationId() throws Exception {
        mockMvc.perform(get("/actuator/health").header(CorrelationIdFilter.HEADER_NAME, "test-correlation-1"))
                .andExpect(header().string(CorrelationIdFilter.HEADER_NAME, "test-correlation-1"));
    }
}

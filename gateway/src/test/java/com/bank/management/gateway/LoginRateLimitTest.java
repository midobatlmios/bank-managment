package com.bank.management.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Task 3.13, "done when": the 21st login gets 429, with the limit from application.yml. In its own
 * class, with its own gateway: it uses up the logins of 127.0.0.1, which GatewayTest needs too.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginRateLimitTest {
    @RegisterExtension
    static final WireMockExtension AUTH = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"))
            .build();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        registry.add("AUTH_BASE_URL", AUTH::baseUrl);
    }

    @Test
    void the21stLoginIs429AndDoesNotReachAuth() {
        AUTH.stubFor(post(urlEqualTo("/auth/login")).willReturn(aResponse().withStatus(401)));
        WebTestClient client = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).build();

        for (int i = 0; i < 20; i++) {
            client.post().uri("/auth/login").exchange().expectStatus().isUnauthorized();
        }

        client.post().uri("/auth/login").exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().exists("Retry-After")
                .expectBody()
                .jsonPath("$.code").isEqualTo("RATE_LIMITED")
                .jsonPath("$.path").isEqualTo("/auth/login")
                .jsonPath("$.correlationId").isNotEmpty();
        AUTH.verify(20, postRequestedFor(urlEqualTo("/auth/login")));
    }
}

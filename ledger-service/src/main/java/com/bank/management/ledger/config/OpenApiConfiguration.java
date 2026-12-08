package com.bank.management.ledger.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What Swagger UI shows at /swagger-ui/index.html.
 *
 * <p>The bearer scheme gives it an "Authorize" button: log in at auth-service, paste the
 * {@code accessToken} once (without "Bearer"), and every "Try it out" call sends it. It expires
 * after 10 minutes.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {
    static final String BEARER = "bearerAuth";

    @Bean
    OpenAPI ledgerOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Ledger Service")
                        .version("0.1.0")
                        .description("Double-entry ledger: accounts, cash desk, transfers, statements, "
                                + "reversals. Errors always use the body from DESIGN §12. "
                                + "Money-moving POSTs need an Idempotency-Key header (8-64 characters)."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("The accessToken from auth-service POST /auth/login")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}

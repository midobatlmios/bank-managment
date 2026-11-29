package com.bank.management.ledger.config;

import com.bank.management.ledger.security.DebugAuthenticationFilter;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * What Swagger UI shows at /swagger-ui/index.html.
 *
 * <p>In dev/test you "log in" with two headers (TemporarySecurityConfiguration). Describing
 * them here gives Swagger UI an "Authorize" button: type a user id and roles once (for example
 * {@code 15} and {@code CUSTOMER}), and every "Try it out" call sends them. Task 3.10 replaces
 * these two schemes with a JWT bearer scheme.
 */
@Configuration(proxyBeanMethods = false)
@Profile({"dev", "test"})
public class OpenApiConfiguration {
    static final String USER_ID = "debugUserId";
    static final String ROLES = "debugRoles";

    @Bean
    OpenAPI ledgerOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Ledger Service")
                        .version("0.1.0")
                        .description("Double-entry ledger: accounts, cash desk, transfers, statements, "
                                + "reversals. Errors always use the body from DESIGN §12. "
                                + "Money-moving POSTs need an Idempotency-Key header (8-64 characters)."))
                .components(new Components()
                        .addSecuritySchemes(USER_ID, header(
                                DebugAuthenticationFilter.USER_ID_HEADER, "Dev only: the user id, e.g. 15"))
                        .addSecuritySchemes(ROLES, header(
                                DebugAuthenticationFilter.ROLES_HEADER,
                                "Dev only: CUSTOMER, EMPLOYEE or ADMIN (comma-separated)")))
                .addSecurityItem(new SecurityRequirement().addList(USER_ID).addList(ROLES));
    }

    private static SecurityScheme header(String name, String description) {
        return new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.HEADER)
                .name(name)
                .description(description);
    }
}

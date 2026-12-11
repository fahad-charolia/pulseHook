package com.github.fahad_charolia.pulseHook.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI metadata and the two authentication schemes. The tenant API is secured by a bearer API key
 * ({@code TenantAuthFilter}) and the admin routes by an {@code X-Admin-Token} header ({@code AdminAuthFilter}).
 * Controllers pick a scheme with {@code @SecurityRequirement}.
 */
@Configuration
public class OpenApiConfig {

    public static final String TENANT_API_KEY = "tenantApiKey";
    public static final String ADMIN_TOKEN = "adminToken";

    @Bean
    public OpenAPI pulseHookOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("PulseHook API")
                        .description("""
                                Multi-tenant webhook delivery engine. Send PulseHook an event once and it delivers it \
                                to every matching endpoint your tenant registered: signed with HMAC-SHA256, retried \
                                with backoff, protected by per-endpoint circuit breakers, with a dead-letter queue.

                                **Delivery is at-least-once.** Receivers should de-duplicate on the \
                                `X-PulseHook-Event-Id` header. No ordering is guaranteed.

                                **Authentication.** Tenant routes use `Authorization: Bearer <api key>`. The routes \
                                under `/api/v1/internal/admin` use the `X-Admin-Token` header.

                                **Field names.** Request bodies are camelCase except where noted (for example \
                                `retryPolicy.max_attempts`); response bodies are snake_case.""")
                        .version("v1")
                        .license(new License().name("MIT").url("https://opensource.org/licenses/MIT")))
                .components(new Components()
                        .addSecuritySchemes(TENANT_API_KEY, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("pk_<live|test>_<prefix>_<secret>")
                                .description("Tenant API key, shown once when the tenant is created or the key is rotated."))
                        .addSecuritySchemes(ADMIN_TOKEN, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Admin-Token")
                                .description("The value of PULSEHOOK_ADMIN_TOKEN. Guards tenant administration only.")));
    }
}

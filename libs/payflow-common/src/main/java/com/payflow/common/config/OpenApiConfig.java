package com.payflow.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Shared SpringDoc OpenAPI 3 configuration exposing Bearer JWT ({@code bearerAuth}) and
 * Merchant S2S API key ({@code apiKeyAuth}) security schemes across all PayFlow servlet services.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";
    public static final String API_KEY_AUTH_SCHEME = "apiKeyAuth";

    @Bean
    public OpenAPI payFlowOpenApi(
            @Value("${spring.application.name:payflow-service}") String applicationName
    ) {
        return new OpenAPI()
                .info(new Info()
                        .title("PayFlow Enterprise — " + applicationName)
                        .version("1.0.0")
                        .description("REST API specification for PayFlow Enterprise (Digital Wallet, "
                                + "Double-Entry Ledger, Merchant Payments, Risk, Audit & Reconciliation).")
                        .contact(new Contact().name("PayFlow Enterprise")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME))
                .addSecurityItem(new SecurityRequirement().addList(API_KEY_AUTH_SCHEME))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH_SCHEME, new SecurityScheme()
                                .name(BEARER_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Short-lived HS256 JWT access token issued by identity-kyc-service."))
                        .addSecuritySchemes(API_KEY_AUTH_SCHEME, new SecurityScheme()
                                .name("X-API-Key")
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .description("Hashed merchant S2S API key (e.g., pf_test_... / pf_live_...).")));
    }
}

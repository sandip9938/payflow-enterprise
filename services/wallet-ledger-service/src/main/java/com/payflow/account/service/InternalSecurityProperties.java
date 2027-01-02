package com.payflow.account.service;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Shared secret configuration authenticating internal service-to-service calls.
 * The token value is intentionally redacted from {@link #toString()}.
 */
@Validated
@ConfigurationProperties(prefix = "payflow.internal")
public record InternalSecurityProperties(
        @NotBlank(message = "payflow.internal.service-token must not be blank")
        String serviceToken
) {
    @Override
    public String toString() {
        return "InternalSecurityProperties{serviceToken=***REDACTED***}";
    }
}

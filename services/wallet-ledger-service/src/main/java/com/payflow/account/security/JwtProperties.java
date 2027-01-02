package com.payflow.account.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed JWT verification configuration bound from {@code payflow.security.jwt.*}.
 * The raw secret is intentionally redacted from {@link #toString()}.
 */
@ConfigurationProperties(prefix = "payflow.security.jwt")
public record JwtProperties(
        String secret,
        String issuer
) {

    public JwtProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("payflow.security.jwt.secret must not be blank");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("payflow.security.jwt.issuer must not be blank");
        }
    }

    @Override
    public String toString() {
        return "JwtProperties[secret=***REDACTED***, issuer=" + issuer + "]";
    }
}

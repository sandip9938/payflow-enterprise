package com.payflow.identity.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed JWT signing and verification configuration bound from {@code payflow.security.jwt.*}.
 * The raw secret is intentionally redacted from {@link #toString()}.
 */
@ConfigurationProperties(prefix = "payflow.security.jwt")
public record JwtProperties(
        String secret,
        String issuer,
        Duration accessTokenTtl
) {

    public JwtProperties {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("payflow.security.jwt.secret must not be blank");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("payflow.security.jwt.issuer must not be blank");
        }
        if (accessTokenTtl == null || accessTokenTtl.isZero() || accessTokenTtl.isNegative()) {
            throw new IllegalArgumentException("payflow.security.jwt.access-token-ttl must be positive");
        }
    }

    @Override
    public String toString() {
        return "JwtProperties[secret=***REDACTED***, issuer=" + issuer
                + ", accessTokenTtl=" + accessTokenTtl + "]";
    }
}

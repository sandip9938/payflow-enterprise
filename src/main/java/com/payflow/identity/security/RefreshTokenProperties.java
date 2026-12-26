package com.payflow.identity.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed refresh token lifetime configuration bound from {@code payflow.security.refresh-token.*}.
 */
@ConfigurationProperties(prefix = "payflow.security.refresh-token")
public record RefreshTokenProperties(Duration ttl) {

    public RefreshTokenProperties {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("payflow.security.refresh-token.ttl must be positive");
        }
    }
}

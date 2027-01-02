package com.payflow.payment.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed configuration for API idempotency key retention bound from
 * {@code payflow.idempotency.*}.
 */
@ConfigurationProperties(prefix = "payflow.idempotency")
public record IdempotencyProperties(Duration ttl) {

    public IdempotencyProperties {
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("payflow.idempotency.ttl must be positive");
        }
    }
}

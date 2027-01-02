package com.payflow.outbox.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payflow.outbox")
public record PaymentOutboxProperties(
        int batchSize,
        int maxAttempts,
        Duration baseBackoff,
        Duration processingLease,
        long pollIntervalMs,
        boolean relayEnabled
) {

    public PaymentOutboxProperties {
        batchSize = batchSize > 0 ? batchSize : 50;
        maxAttempts = maxAttempts > 0 ? maxAttempts : 5;
        baseBackoff = baseBackoff != null && !baseBackoff.isNegative() ? baseBackoff : Duration.ofSeconds(10);
        processingLease = processingLease != null && !processingLease.isZero() && !processingLease.isNegative()
                ? processingLease
                : Duration.ofSeconds(30);
        pollIntervalMs = pollIntervalMs > 0 ? pollIntervalMs : 5_000L;
    }
}

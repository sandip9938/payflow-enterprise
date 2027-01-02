package com.payflow.outbox.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payflow.outbox")
public record OutboxProperties(
        int batchSize,
        int maxAttempts,
        Duration baseBackoff,
        Duration processingLease,
        Duration connectTimeout,
        Duration readTimeout,
        long pollIntervalMs,
        boolean schedulerEnabled,
        Boolean allowInsecureHttp
) {

    public OutboxProperties {
        batchSize = batchSize > 0 ? batchSize : 50;
        maxAttempts = maxAttempts > 0 ? maxAttempts : 5;
        baseBackoff = baseBackoff != null && !baseBackoff.isNegative() ? baseBackoff : Duration.ofSeconds(10);
        processingLease = processingLease != null && !processingLease.isZero() && !processingLease.isNegative()
                ? processingLease
                : Duration.ofSeconds(30);
        connectTimeout = connectTimeout != null ? connectTimeout : Duration.ofSeconds(2);
        readTimeout = readTimeout != null ? readTimeout : Duration.ofSeconds(5);
        pollIntervalMs = pollIntervalMs > 0 ? pollIntervalMs : 5_000L;
        allowInsecureHttp = allowInsecureHttp != null ? allowInsecureHttp : Boolean.FALSE;
    }
}

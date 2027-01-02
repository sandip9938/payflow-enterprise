package com.payflow.outbox.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "payflow.outbox", name = "relay-enabled", havingValue = "true", matchIfMissing = false)
public class PaymentOutboxSchedulingConfig {
}

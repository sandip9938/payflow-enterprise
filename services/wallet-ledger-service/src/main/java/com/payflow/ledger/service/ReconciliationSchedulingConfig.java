package com.payflow.ledger.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(
        prefix = "payflow.reconciliation",
        name = "scheduler-enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class ReconciliationSchedulingConfig {
}

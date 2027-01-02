package com.payflow.payment.config;

import com.payflow.payment.service.IdempotencyProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers strongly typed configuration properties for the payment module.
 */
@Configuration
@EnableConfigurationProperties(IdempotencyProperties.class)
public class PaymentConfig {
}

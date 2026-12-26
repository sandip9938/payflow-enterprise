package com.payflow.kyc.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers KYC module configuration properties.
 */
@Configuration
@EnableConfigurationProperties(KycLimitProperties.class)
public class KycConfig {
}

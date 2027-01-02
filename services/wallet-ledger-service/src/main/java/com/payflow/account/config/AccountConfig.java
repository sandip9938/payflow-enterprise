package com.payflow.account.config;

import com.payflow.account.service.AccountProvisioningProperties;
import com.payflow.account.service.InternalSecurityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers strongly-typed configuration properties for the account module.
 */
@Configuration
@EnableConfigurationProperties({AccountProvisioningProperties.class, InternalSecurityProperties.class})
public class AccountConfig {
}

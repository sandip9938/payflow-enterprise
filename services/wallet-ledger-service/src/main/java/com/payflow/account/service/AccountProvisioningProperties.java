package com.payflow.account.service;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing default wallet provisioning behavior.
 */
@Validated
@ConfigurationProperties(prefix = "payflow.account")
public record AccountProvisioningProperties(
        @NotBlank
        @Pattern(regexp = "^[A-Z]{3}$", message = "defaultCurrency must be a 3-letter uppercase ISO code")
        String defaultCurrency
) {
}

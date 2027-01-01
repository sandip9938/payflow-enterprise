package com.payflow.identity.integration;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration for internal HTTP calls from {@code identity-kyc-service} to
 * {@code wallet-ledger-service}. The shared token is redacted from {@link #toString()}.
 */
@Validated
@ConfigurationProperties(prefix = "payflow.wallet-ledger")
public record WalletLedgerClientProperties(
        boolean provisioningEnabled,
        @NotBlank(message = "payflow.wallet-ledger.base-url must not be blank")
        String baseUrl,
        @NotBlank(message = "payflow.wallet-ledger.internal-service-token must not be blank")
        String internalServiceToken,
        @NotBlank
        @Pattern(regexp = "^[A-Z]{3}$", message = "defaultCurrency must be a 3-letter uppercase ISO code")
        String defaultCurrency,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout
) {
    @Override
    public String toString() {
        return "WalletLedgerClientProperties{"
                + "provisioningEnabled=" + provisioningEnabled
                + ", baseUrl='" + baseUrl + '\''
                + ", internalServiceToken=***REDACTED***"
                + ", defaultCurrency='" + defaultCurrency + '\''
                + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout
                + '}';
    }
}

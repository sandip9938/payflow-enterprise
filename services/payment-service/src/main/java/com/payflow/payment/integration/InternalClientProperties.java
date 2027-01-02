package com.payflow.payment.integration;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed configuration for outbound internal service-to-service HTTP calls.
 */
@ConfigurationProperties(prefix = "payflow.clients")
public record InternalClientProperties(
        String walletLedgerBaseUrl,
        String identityBaseUrl,
        String merchantBaseUrl,
        String internalServiceToken,
        Duration connectTimeout,
        Duration readTimeout
) {

    public InternalClientProperties {
        if (walletLedgerBaseUrl == null || walletLedgerBaseUrl.isBlank()) {
            throw new IllegalArgumentException("payflow.clients.wallet-ledger-base-url must not be blank");
        }
        if (identityBaseUrl == null || identityBaseUrl.isBlank()) {
            throw new IllegalArgumentException("payflow.clients.identity-base-url must not be blank");
        }
        if (merchantBaseUrl == null || merchantBaseUrl.isBlank()) {
            throw new IllegalArgumentException("payflow.clients.merchant-base-url must not be blank");
        }
        if (internalServiceToken == null || internalServiceToken.isBlank()) {
            throw new IllegalArgumentException("payflow.clients.internal-service-token must not be blank");
        }
        if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) {
            connectTimeout = Duration.ofSeconds(2);
        }
        if (readTimeout == null || readTimeout.isZero() || readTimeout.isNegative()) {
            readTimeout = Duration.ofSeconds(5);
        }
    }

    @Override
    public String toString() {
        return "InternalClientProperties[walletLedgerBaseUrl=" + walletLedgerBaseUrl
                + ", identityBaseUrl=" + identityBaseUrl
                + ", merchantBaseUrl=" + merchantBaseUrl
                + ", internalServiceToken=***REDACTED***"
                + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + "]";
    }
}

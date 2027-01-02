package com.payflow.merchant.integration;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payflow.clients")
public record InternalClientProperties(
        String walletLedgerBaseUrl,
        String identityBaseUrl,
        String paymentBaseUrl,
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
        if (paymentBaseUrl == null || paymentBaseUrl.isBlank()) {
            throw new IllegalArgumentException("payflow.clients.payment-base-url must not be blank");
        }
        if (internalServiceToken == null || internalServiceToken.isBlank()) {
            throw new IllegalArgumentException("payflow.clients.internal-service-token must not be blank");
        }
        connectTimeout = connectTimeout != null ? connectTimeout : Duration.ofSeconds(2);
        readTimeout = readTimeout != null ? readTimeout : Duration.ofSeconds(5);
    }
}

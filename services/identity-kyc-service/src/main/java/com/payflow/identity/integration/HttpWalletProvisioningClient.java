package com.payflow.identity.integration;

import com.payflow.common.web.CorrelationIdFilter;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * {@link RestClient}-based adapter calling {@code POST /internal/v1/accounts/personal}
 * on {@code wallet-ledger-service}.
 */
@Component
public class HttpWalletProvisioningClient implements WalletProvisioningClient {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";
    public static final String PROVISION_PERSONAL_PATH = "/internal/v1/accounts/personal";

    private final RestClient restClient;
    private final WalletLedgerClientProperties properties;

    public HttpWalletProvisioningClient(
            @Qualifier("walletLedgerRestClient") RestClient restClient,
            WalletLedgerClientProperties properties
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Override
    public void provisionPersonalWallet(UUID userId, String currency) {
        Objects.requireNonNull(userId, "userId must not be null");
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }

        RestClient.RequestBodySpec request = restClient.post()
                .uri(PROVISION_PERSONAL_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .header(INTERNAL_TOKEN_HEADER, properties.internalServiceToken());

        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            request.header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId);
        }

        request.body(new ProvisionWalletPayload(userId, currency))
                .retrieve()
                .toBodilessEntity();
    }

    record ProvisionWalletPayload(UUID ownerUserId, String currency) {
    }
}

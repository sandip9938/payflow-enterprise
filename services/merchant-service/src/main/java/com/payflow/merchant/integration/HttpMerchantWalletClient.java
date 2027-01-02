package com.payflow.merchant.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class HttpMerchantWalletClient implements MerchantWalletClient {

    private final RestClient restClient;
    private final InternalClientProperties properties;
    private final ObjectMapper objectMapper;

    public HttpMerchantWalletClient(
            @Qualifier("walletLedgerRestClient") RestClient restClient,
            InternalClientProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public UUID provisionMerchantWallet(UUID merchantId, UUID ownerUserId, String currency) {
        Objects.requireNonNull(merchantId, "merchantId must not be null");
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        RestClient.RequestBodySpec bodySpec = restClient.post()
                .uri("internal/v1/accounts/merchant")
                .contentType(MediaType.APPLICATION_JSON);
        InternalClientSupport.applyHeaders(bodySpec, properties.internalServiceToken());
        WalletResponse response = bodySpec.body(Map.of(
                        "merchantId", merchantId,
                        "ownerUserId", ownerUserId,
                        "currency", currency
                ))
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "WALLET_PROVISIONING_FAILED");
                })
                .body(WalletResponse.class);
        if (response == null || response.id() == null) {
            throw new IllegalStateException("Wallet provisioning returned empty account response");
        }
        return response.id();
    }

    private record WalletResponse(UUID id) {
    }
}

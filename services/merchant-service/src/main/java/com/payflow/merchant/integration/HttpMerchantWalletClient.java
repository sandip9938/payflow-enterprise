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

    @Override
    public AccountSnapshot getAccount(UUID accountId) {
        Objects.requireNonNull(accountId, "accountId must not be null");
        var spec = InternalClientSupport.applyHeaders(
                restClient.get().uri("internal/v1/accounts/{accountId}", accountId),
                properties.internalServiceToken());
        return spec.retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "LEDGER_SERVICE_ERROR");
                })
                .body(AccountSnapshot.class);
    }

    @Override
    public AccountSnapshot getSystemAccount(String accountType, String currency) {
        var spec = InternalClientSupport.applyHeaders(
                restClient.get().uri(uriBuilder -> uriBuilder
                        .path("internal/v1/accounts/system")
                        .queryParam("accountType", accountType)
                        .queryParam("currency", currency)
                        .build()),
                properties.internalServiceToken());
        return spec.retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "LEDGER_SERVICE_ERROR");
                })
                .body(AccountSnapshot.class);
    }

    @Override
    public JournalPostingResponse postJournal(JournalPostingPayload payload) {
        Objects.requireNonNull(payload, "payload must not be null");
        RestClient.RequestBodySpec bodySpec = restClient.post()
                .uri("internal/v1/ledger/postings")
                .contentType(MediaType.APPLICATION_JSON);
        InternalClientSupport.applyHeaders(bodySpec, properties.internalServiceToken());
        return bodySpec.body(payload)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "LEDGER_POSTING_FAILED");
                })
                .body(JournalPostingResponse.class);
    }

    private record WalletResponse(UUID id) {
    }
}

package com.payflow.payment.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * {@link RestClient}-based adapter for internal account and ledger endpoints on
 * {@code wallet-ledger-service}.
 */
@Component
public class HttpWalletLedgerClient implements WalletLedgerClient {

    private final RestClient restClient;
    private final InternalClientProperties properties;
    private final ObjectMapper objectMapper;

    public HttpWalletLedgerClient(
            @Qualifier("walletLedgerRestClient") RestClient restClient,
            InternalClientProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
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
    public List<AccountSnapshot> getAccountsByOwner(UUID ownerUserId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        var spec = InternalClientSupport.applyHeaders(
                restClient.get().uri(uriBuilder -> uriBuilder
                        .path("internal/v1/accounts")
                        .queryParam("ownerUserId", ownerUserId)
                        .build()),
                properties.internalServiceToken());
        List<AccountSnapshot> accounts = spec.retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "LEDGER_SERVICE_ERROR");
                })
                .body(new ParameterizedTypeReference<>() {
                });
        return accounts != null ? accounts : List.of();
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
}

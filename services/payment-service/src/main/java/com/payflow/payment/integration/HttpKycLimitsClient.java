package com.payflow.payment.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * {@link RestClient}-based adapter for {@code GET /internal/v1/kyc/{userId}/limits} on
 * {@code identity-kyc-service}.
 */
@Component
public class HttpKycLimitsClient implements KycLimitsClient {

    private final RestClient restClient;
    private final InternalClientProperties properties;
    private final ObjectMapper objectMapper;

    public HttpKycLimitsClient(
            @Qualifier("identityRestClient") RestClient restClient,
            InternalClientProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public KycLimitsSnapshot getLimits(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        var spec = InternalClientSupport.applyHeaders(
                restClient.get().uri("internal/v1/kyc/{userId}/limits", userId),
                properties.internalServiceToken());
        return spec.retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "KYC_SERVICE_ERROR");
                })
                .body(KycLimitsSnapshot.class);
    }
}

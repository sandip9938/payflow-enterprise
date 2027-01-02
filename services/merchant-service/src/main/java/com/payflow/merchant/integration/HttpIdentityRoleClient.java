package com.payflow.merchant.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class HttpIdentityRoleClient implements IdentityRoleClient {

    private final RestClient restClient;
    private final InternalClientProperties properties;
    private final ObjectMapper objectMapper;

    public HttpIdentityRoleClient(
            @Qualifier("identityRestClient") RestClient restClient,
            InternalClientProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public void grantMerchantRole(UUID userId) {
        Objects.requireNonNull(userId, "userId must not be null");
        var spec = InternalClientSupport.applyHeaders(
                restClient.post().uri("internal/v1/users/{userId}/roles/merchant", userId),
                properties.internalServiceToken());
        spec.retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "IDENTITY_SERVICE_ERROR");
                })
                .toBodilessEntity();
    }
}

package com.payflow.merchant.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class HttpPaymentOrchestrationClient implements PaymentOrchestrationClient {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final RestClient restClient;
    private final InternalClientProperties properties;
    private final ObjectMapper objectMapper;

    public HttpPaymentOrchestrationClient(
            @Qualifier("paymentRestClient") RestClient restClient,
            InternalClientProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public PaymentClientResult collectMerchantPayment(String idempotencyKey, MerchantPaymentPayload payload) {
        Objects.requireNonNull(payload, "payload must not be null");
        RestClient.RequestBodySpec bodySpec = restClient.post()
                .uri("internal/v1/merchant-payments")
                .contentType(MediaType.APPLICATION_JSON);
        InternalClientSupport.applyHeaders(bodySpec, properties.internalServiceToken());
        if (idempotencyKey != null) {
            bodySpec.header(IDEMPOTENCY_KEY_HEADER, idempotencyKey);
        }
        var response = bodySpec.body(payload)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, resp) -> {
                    throw InternalClientSupport.translateProblem(resp, objectMapper, "PAYMENT_SERVICE_ERROR");
                })
                .toEntity(String.class);
        return new PaymentClientResult(response.getStatusCode().value(), response.getBody());
    }
}

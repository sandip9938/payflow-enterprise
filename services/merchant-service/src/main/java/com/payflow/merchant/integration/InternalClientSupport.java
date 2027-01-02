package com.payflow.merchant.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.CorrelationIdFilter;
import java.io.IOException;
import java.util.Objects;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;

final class InternalClientSupport {

    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";

    private InternalClientSupport() {
    }

    static RestClient.RequestHeadersSpec<?> applyHeaders(RestClient.RequestHeadersSpec<?> spec, String internalToken) {
        spec.header(INTERNAL_TOKEN_HEADER, internalToken);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            spec.header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId);
        }
        return spec;
    }

    static PayFlowException translateProblem(ClientHttpResponse response, ObjectMapper objectMapper, String fallbackCode)
            throws IOException {
        HttpStatus status = HttpStatus.resolve(response.getStatusCode().value());
        String errorCode = fallbackCode;
        String detail = "Downstream service request failed.";
        try {
            JsonNode root = objectMapper.readTree(response.getBody());
            if (root != null && root.isObject()) {
                if (root.hasNonNull("errorCode")) {
                    errorCode = root.get("errorCode").asText();
                }
                if (root.hasNonNull("detail")) {
                    detail = root.get("detail").asText();
                }
            }
        } catch (IOException ignored) {
            // Fall back to generic message.
        }
        Objects.requireNonNull(status, "Unknown HTTP status");
        HttpStatus effectiveStatus = status.is5xxServerError() ? HttpStatus.BAD_GATEWAY : status;
        return switch (status) {
            case NOT_FOUND -> new ResourceNotFoundException(errorCode, detail);
            case FORBIDDEN -> new ForbiddenOperationException(errorCode, detail);
            case CONFLICT -> new ConflictException(errorCode, detail);
            case UNPROCESSABLE_ENTITY -> new BusinessRuleException(errorCode, detail);
            case UNAUTHORIZED -> new PayFlowException(
                    HttpStatus.BAD_GATEWAY,
                    "DOWNSTREAM_AUTH_ERROR",
                    "Downstream Service Error",
                    "Internal downstream authentication failed."
            ) {
            };
            default -> new PayFlowException(
                    effectiveStatus,
                    errorCode,
                    "Downstream Service Error",
                    detail
            ) {
            };
        };
    }
}

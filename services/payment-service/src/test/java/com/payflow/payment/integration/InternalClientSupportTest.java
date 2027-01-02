package com.payflow.payment.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpResponse;

class InternalClientSupportTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void translateProblemMapsDownstreamUnauthorizedToBadGatewayWithGenericMessage() throws IOException {
        MockClientHttpResponse response = new MockClientHttpResponse(
                "{\"errorCode\":\"INVALID_INTERNAL_TOKEN\",\"detail\":\"secret token mismatch\"}"
                        .getBytes(StandardCharsets.UTF_8),
                HttpStatus.UNAUTHORIZED
        );

        PayFlowException ex = InternalClientSupport.translateProblem(response, objectMapper, "FALLBACK");

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(ex.getErrorCode()).isEqualTo("DOWNSTREAM_AUTH_ERROR");
        assertThat(ex.getTitle()).isEqualTo("Downstream Service Error");
        assertThat(ex.getMessage()).isEqualTo("Internal downstream authentication failed.");
        assertThat(ex.getMessage()).doesNotContain("secret token mismatch");
    }

    @Test
    void translateProblemMapsServerErrorsToBadGatewayAndPreservesClientExceptionTypes() throws IOException {
        MockClientHttpResponse serverErr = new MockClientHttpResponse(
                "{\"errorCode\":\"LEDGER_DOWN\",\"detail\":\"database unreachable\"}"
                        .getBytes(StandardCharsets.UTF_8),
                HttpStatus.INTERNAL_SERVER_ERROR
        );
        PayFlowException mapped500 = InternalClientSupport.translateProblem(serverErr, objectMapper, "FALLBACK");
        assertThat(mapped500.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(mapped500.getErrorCode()).isEqualTo("LEDGER_DOWN");
        assertThat(mapped500.getMessage()).isEqualTo("database unreachable");

        assertThat(InternalClientSupport.translateProblem(
                jsonResponse(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "Account missing"),
                objectMapper, "FALLBACK"))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting(PayFlowException::getErrorCode, PayFlowException::getMessage)
                .containsExactly("ACCOUNT_NOT_FOUND", "Account missing");

        assertThat(InternalClientSupport.translateProblem(
                jsonResponse(HttpStatus.FORBIDDEN, "FORBIDDEN_OP", "Denied"),
                objectMapper, "FALLBACK"))
                .isInstanceOf(ForbiddenOperationException.class)
                .extracting(PayFlowException::getErrorCode, PayFlowException::getMessage)
                .containsExactly("FORBIDDEN_OP", "Denied");

        assertThat(InternalClientSupport.translateProblem(
                jsonResponse(HttpStatus.CONFLICT, "DUPLICATE_REF", "Already exists"),
                objectMapper, "FALLBACK"))
                .isInstanceOf(ConflictException.class)
                .extracting(PayFlowException::getErrorCode, PayFlowException::getMessage)
                .containsExactly("DUPLICATE_REF", "Already exists");

        assertThat(InternalClientSupport.translateProblem(
                jsonResponse(HttpStatus.UNPROCESSABLE_ENTITY, "ACCOUNT_NOT_ACTIVE", "Frozen"),
                objectMapper, "FALLBACK"))
                .isInstanceOf(BusinessRuleException.class)
                .extracting(PayFlowException::getErrorCode, PayFlowException::getMessage)
                .containsExactly("ACCOUNT_NOT_ACTIVE", "Frozen");
    }

    @Test
    void translateProblemFallsBackWhenBodyIsNotJson() throws IOException {
        MockClientHttpResponse response = new MockClientHttpResponse(
                "not-json".getBytes(StandardCharsets.UTF_8),
                HttpStatus.SERVICE_UNAVAILABLE
        );

        PayFlowException ex = InternalClientSupport.translateProblem(response, objectMapper, "FALLBACK_CODE");

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(ex.getErrorCode()).isEqualTo("FALLBACK_CODE");
        assertThat(ex.getMessage()).isEqualTo("Downstream service request failed.");
    }

    private static MockClientHttpResponse jsonResponse(HttpStatus status, String errorCode, String detail) {
        String body = "{\"errorCode\":\"" + errorCode + "\",\"detail\":\"" + detail + "\"}";
        return new MockClientHttpResponse(body.getBytes(StandardCharsets.UTF_8), status);
    }
}

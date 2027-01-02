package com.payflow.merchant.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class MerchantInternalClientsTest {

    private static final String TOKEN = "test-internal-token";
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final InternalClientProperties props = new InternalClientProperties(
            "http://wallet-ledger/", "http://identity/", "http://payment/",
            TOKEN, Duration.ofSeconds(2), Duration.ofSeconds(5));

    @Test
    void walletClientProvisionsMerchantWalletAndTranslatesErrors() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://wallet-ledger/");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpMerchantWalletClient client = new HttpMerchantWalletClient(builder.build(), props, objectMapper);

        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();

        server.expect(requestTo("http://wallet-ledger/internal/v1/accounts/merchant"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andRespond(withSuccess("{\"id\":\"" + walletId + "\"}", MediaType.APPLICATION_JSON));

        assertThat(client.provisionMerchantWallet(merchantId, ownerId, "INR")).isEqualTo(walletId);
        server.verify();
        server.reset();

        server.expect(requestTo("http://wallet-ledger/internal/v1/accounts/merchant"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"errorCode\":\"INTERNAL_UNAUTHORIZED\",\"detail\":\"bad token\"}"));

        assertThatThrownBy(() -> client.provisionMerchantWallet(merchantId, ownerId, "INR"))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "DOWNSTREAM_AUTH_ERROR");

        server.verify();
    }

    @Test
    void identityRoleClientGrantsMerchantRoleAndTranslates404() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://identity/");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpIdentityRoleClient client = new HttpIdentityRoleClient(builder.build(), props, objectMapper);

        UUID userId = UUID.randomUUID();
        server.expect(requestTo("http://identity/internal/v1/users/" + userId + "/roles/merchant"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andRespond(withSuccess("{\"userId\":\"" + userId + "\",\"roles\":[\"ROLE_MERCHANT\"]}",
                        MediaType.APPLICATION_JSON));

        client.grantMerchantRole(userId);
        server.verify();
        server.reset();

        UUID missingId = UUID.randomUUID();
        server.expect(requestTo("http://identity/internal/v1/users/" + missingId + "/roles/merchant"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"errorCode\":\"USER_NOT_FOUND\",\"detail\":\"Missing user\"}"));

        assertThatThrownBy(() -> client.grantMerchantRole(missingId))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("errorCode")
                .isEqualTo("USER_NOT_FOUND");

        server.verify();
    }
}

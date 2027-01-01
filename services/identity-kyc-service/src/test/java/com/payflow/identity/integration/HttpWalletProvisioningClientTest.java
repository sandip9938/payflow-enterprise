package com.payflow.identity.integration;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.payflow.common.web.CorrelationIdFilter;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class HttpWalletProvisioningClientTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void postsPersonalWalletRequestWithInternalTokenAndCorrelationId() {
        WalletLedgerClientProperties properties = new WalletLedgerClientProperties(
                true,
                "http://wallet-ledger.test:8082",
                "secret-internal-token",
                "INR",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.baseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpWalletProvisioningClient client = new HttpWalletProvisioningClient(builder.build(), properties);

        UUID userId = UUID.randomUUID();
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-wallet-prov-1");

        server.expect(requestTo("http://wallet-ledger.test:8082/internal/v1/accounts/personal"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpWalletProvisioningClient.INTERNAL_TOKEN_HEADER, "secret-internal-token"))
                .andExpect(header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-wallet-prov-1"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.ownerUserId").value(userId.toString()))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andRespond(withStatus(HttpStatus.CREATED));

        client.provisionPersonalWallet(userId, "INR");

        server.verify();
    }
}

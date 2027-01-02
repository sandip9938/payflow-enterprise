package com.payflow.identity.integration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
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
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

class HttpWalletProvisioningClientTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void postsPersonalWalletRequestWithInternalTokenAndCorrelationId() {
        TestHarness harness = harness("http://wallet-ledger.test:8082");
        UUID userId = UUID.randomUUID();
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-wallet-prov-1");

        harness.server.expect(requestTo("http://wallet-ledger.test:8082/internal/v1/accounts/personal"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpWalletProvisioningClient.INTERNAL_TOKEN_HEADER, "secret-internal-token"))
                .andExpect(header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-wallet-prov-1"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.ownerUserId").value(userId.toString()))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andRespond(withStatus(HttpStatus.CREATED));

        harness.client.provisionPersonalWallet(userId, "INR");

        harness.server.verify();
    }

    @Test
    void joinsRelativePathCleanlyWithSubpathBaseUrl() {
        TestHarness harness = harness("http://wallet-ledger.test:8082/ledger/");
        UUID userId = UUID.randomUUID();

        harness.server.expect(requestTo("http://wallet-ledger.test:8082/ledger/internal/v1/accounts/personal"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(headerDoesNotExist(CorrelationIdFilter.CORRELATION_ID_HEADER))
                .andRespond(withStatus(HttpStatus.CREATED));

        harness.client.provisionPersonalWallet(userId, "INR");

        harness.server.verify();
    }

    @Test
    void idempotent200OkReplaySucceedsAndOmitsAbsentCorrelationId() {
        TestHarness harness = harness("http://wallet-ledger.test:8082");
        UUID userId = UUID.randomUUID();

        harness.server.expect(requestTo("http://wallet-ledger.test:8082/internal/v1/accounts/personal"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(headerDoesNotExist(CorrelationIdFilter.CORRELATION_ID_HEADER))
                .andRespond(withStatus(HttpStatus.OK));

        assertThatCode(() -> harness.client.provisionPersonalWallet(userId, "INR"))
                .doesNotThrowAnyException();

        harness.server.verify();
    }

    @Test
    void propagates401And500AsExpectedRestClientExceptions() {
        TestHarness unauthorizedHarness = harness("http://wallet-ledger.test:8082");
        UUID userId = UUID.randomUUID();

        unauthorizedHarness.server.expect(requestTo("http://wallet-ledger.test:8082/internal/v1/accounts/personal"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> unauthorizedHarness.client.provisionPersonalWallet(userId, "INR"))
                .isInstanceOf(HttpClientErrorException.Unauthorized.class);
        unauthorizedHarness.server.verify();

        TestHarness serverErrorHarness = harness("http://wallet-ledger.test:8082");
        serverErrorHarness.server.expect(requestTo("http://wallet-ledger.test:8082/internal/v1/accounts/personal"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> serverErrorHarness.client.provisionPersonalWallet(userId, "INR"))
                .isInstanceOf(HttpServerErrorException.InternalServerError.class);
        serverErrorHarness.server.verify();
    }

    @Test
    void rejectsNullUserIdAndBlankCurrency() {
        TestHarness harness = harness("http://wallet-ledger.test:8082");
        UUID userId = UUID.randomUUID();

        assertThatThrownBy(() -> harness.client.provisionPersonalWallet(null, "INR"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> harness.client.provisionPersonalWallet(userId, "   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> harness.client.provisionPersonalWallet(userId, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static TestHarness harness(String baseUrl) {
        WalletLedgerClientProperties properties = new WalletLedgerClientProperties(
                true,
                baseUrl,
                "secret-internal-token",
                "INR",
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.baseUrl());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpWalletProvisioningClient client = new HttpWalletProvisioningClient(builder.build(), properties);
        return new TestHarness(server, client);
    }

    private record TestHarness(MockRestServiceServer server, HttpWalletProvisioningClient client) {
    }
}

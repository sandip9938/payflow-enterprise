package com.payflow.merchant.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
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

    @Test
    void paymentClientCollectsPaymentAndTranslates401To502() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://payment/");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpPaymentOrchestrationClient client = new HttpPaymentOrchestrationClient(builder.build(), props, objectMapper);

        PaymentOrchestrationClient.MerchantPaymentPayload payload =
                new PaymentOrchestrationClient.MerchantPaymentPayload(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 150,
                        UUID.randomUUID(), new java.math.BigDecimal("1000.00"), "INR", "Order #1");

        server.expect(requestTo("http://payment/internal/v1/merchant-payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andExpect(header("Idempotency-Key", "idem-mrc-1"))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":\"SUCCEEDED\",\"feeAmount\":15.0000}"));

        var result = client.collectMerchantPayment("idem-mrc-1", payload);
        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body()).contains("\"feeAmount\":15.0000");
        server.verify();
        server.reset();

        server.expect(requestTo("http://payment/internal/v1/merchant-payments"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andExpect(header("Idempotency-Key", "idem-mrc-2"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"errorCode\":\"INTERNAL_UNAUTHORIZED\",\"detail\":\"secret mismatch\"}"));

        assertThatThrownBy(() -> client.collectMerchantPayment("idem-mrc-2", payload))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "DOWNSTREAM_AUTH_ERROR");

        server.verify();
    }

    @Test
    void walletClientGetAccountSystemAccountAndPostJournalWorkAndTranslateErrors() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://wallet-ledger/");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpMerchantWalletClient client = new HttpMerchantWalletClient(builder.build(), props, objectMapper);

        UUID accountId = UUID.randomUUID();
        UUID sysAccountId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        // getAccount
        server.expect(requestTo("http://wallet-ledger/internal/v1/accounts/" + accountId))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andRespond(withSuccess(
                        "{\"id\":\"" + accountId + "\",\"accountType\":\"MERCHANT\",\"currency\":\"INR\",\"balance\":500.0000,\"status\":\"ACTIVE\"}",
                        MediaType.APPLICATION_JSON));
        var account = client.getAccount(accountId);
        assertThat(account.id()).isEqualTo(accountId);
        assertThat(account.balance()).isEqualByComparingTo("500.0000");
        server.verify();
        server.reset();

        // getSystemAccount
        server.expect(requestTo("http://wallet-ledger/internal/v1/accounts/system?accountType=SYSTEM_SETTLEMENT&currency=INR"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andRespond(withSuccess(
                        "{\"id\":\"" + sysAccountId + "\",\"accountType\":\"SYSTEM_SETTLEMENT\",\"currency\":\"INR\",\"balance\":0.0000,\"status\":\"ACTIVE\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.getSystemAccount("SYSTEM_SETTLEMENT", "INR").id()).isEqualTo(sysAccountId);
        server.verify();
        server.reset();

        // postJournal success + 409 DUPLICATE_JOURNAL_REFERENCE translation
        MerchantWalletClient.JournalPostingPayload payload = new MerchantWalletClient.JournalPostingPayload(
                "STL-1", "SETTLEMENT", "INR", "Settlement", null, UUID.randomUUID(),
                java.util.List.of(
                        new MerchantWalletClient.JournalPostingPayload.Leg(accountId, "DEBIT", new java.math.BigDecimal("100.0000")),
                        new MerchantWalletClient.JournalPostingPayload.Leg(sysAccountId, "CREDIT", new java.math.BigDecimal("100.0000"))
                ));
        server.expect(requestTo("http://wallet-ledger/internal/v1/ledger/postings"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andRespond(withSuccess(
                        "{\"journalId\":\"" + journalId + "\",\"referenceCode\":\"STL-1\",\"txType\":\"SETTLEMENT\",\"currency\":\"INR\"}",
                        MediaType.APPLICATION_JSON));
        assertThat(client.postJournal(payload).journalId()).isEqualTo(journalId);
        server.verify();
        server.reset();

        server.expect(requestTo("http://wallet-ledger/internal/v1/ledger/postings"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .body("{\"errorCode\":\"DUPLICATE_JOURNAL_REFERENCE\",\"detail\":\"Duplicate ref\"}"));
        assertThatThrownBy(() -> client.postJournal(payload))
                .isInstanceOf(com.payflow.common.exception.ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("DUPLICATE_JOURNAL_REFERENCE");
        server.verify();
    }

    @Test
    void auditClientMasksSecretsSetsHeadersAndSwallows500Errors() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://payment/");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MerchantAuditClient client = new MerchantAuditClient(builder.build(), props, true);

        UUID actorId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();
        java.util.Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        metadata.put("keyPrefix", "pf_test_abcd1234");
        metadata.put("apiKey", "pf_test_raw_secret");
        metadata.put("signingSecret", "whsec_raw_secret");

        server.expect(requestTo("http://payment/internal/v1/audit-logs"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Token", TOKEN))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("***REDACTED***")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("pf_test_raw_secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("whsec_raw_secret"))))
                .andRespond(withStatus(HttpStatus.ACCEPTED));

        client.record(actorId, "ROLE_MERCHANT", "API_KEY_REVOKED", "MERCHANT_API_KEY", entityId, metadata);
        server.verify();
        server.reset();

        // 500 error must be swallowed without throwing
        server.expect(requestTo("http://payment/internal/v1/audit-logs"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatCode(() -> client.record(
                actorId, "ROLE_MERCHANT", "API_KEY_REVOKED", "MERCHANT_API_KEY", entityId, metadata))
                .doesNotThrowAnyException();
        server.verify();
    }
}

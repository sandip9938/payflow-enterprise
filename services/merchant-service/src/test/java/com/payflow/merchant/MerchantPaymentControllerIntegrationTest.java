package com.payflow.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.merchant.integration.HttpPaymentOrchestrationClient;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.integration.PaymentOrchestrationClient;
import com.payflow.merchant.integration.PaymentOrchestrationClient.MerchantPaymentPayload;
import com.payflow.merchant.integration.PaymentOrchestrationClient.PaymentClientResult;
import com.payflow.merchant.security.MerchantApiKeyAuthenticationFilter;
import com.payflow.merchant.security.RoleName;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class MerchantPaymentControllerIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private MerchantWalletClient walletClient;

    @MockitoBean
    private IdentityRoleClient identityRoleClient;

    @MockitoBean
    private PaymentOrchestrationClient paymentClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM settlement_payouts");
        jdbcTemplate.update("DELETE FROM webhook_endpoints");
        jdbcTemplate.update("DELETE FROM merchant_api_keys");
        jdbcTemplate.update("DELETE FROM merchants");
    }

    @Test
    void collectsMerchantPaymentWithApiKeyAndRejectsInvalidKeyOrMissingIdempotencyKey() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT));

        MvcResult onboard = mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Checkout Co","businessCategory":"RETAIL","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID merchantId = UUID.fromString(
                objectMapper.readTree(onboard.getResponse().getContentAsString()).get("id").asText());

        MvcResult keyResult = mockMvc.perform(post("/api/v1/merchants/me/api-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"S2S Checkout\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String apiKey = objectMapper.readTree(keyResult.getResponse().getContentAsString()).get("apiKey").asText();

        String body = """
                {"customerAccountId":"%s","amount":1000.00,"currency":"INR","description":"Order 99"}
                """.formatted(customerWalletId);

        // Invalid API key -> 401
        mockMvc.perform(post("/api/v1/merchant-payments")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, "pf_test_deadbeef_" + "0".repeat(32))
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "chk-bad-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));

        // Missing Idempotency-Key -> 400
        mockMvc.perform(post("/api/v1/merchant-payments")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_IDEMPOTENCY_KEY"));

        verifyNoInteractions(paymentClient);

        // Valid API key + Idempotency-Key forwards merchant feeBps (150) & walletAccountId
        when(paymentClient.collectMerchantPayment(eq("chk-001"), any(MerchantPaymentPayload.class)))
                .thenReturn(new PaymentClientResult(201,
                        "{\"status\":\"SUCCEEDED\",\"feeAmount\":15.0000,\"netMerchantAmount\":985.0000}"));

        mockMvc.perform(post("/api/v1/merchant-payments")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, apiKey)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "chk-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.feeAmount").value(15.0))
                .andExpect(jsonPath("$.netMerchantAmount").value(985.0));

        ArgumentCaptor<MerchantPaymentPayload> captor = ArgumentCaptor.forClass(MerchantPaymentPayload.class);
        verify(paymentClient).collectMerchantPayment(eq("chk-001"), captor.capture());
        assertThat(captor.getValue().merchantId()).isEqualTo(merchantId);
        assertThat(captor.getValue().merchantWalletAccountId()).isEqualTo(merchantWalletId);
        assertThat(captor.getValue().feeBps()).isEqualTo(150);
        assertThat(captor.getValue().amount()).isEqualByComparingTo(new BigDecimal("1000.00"));

        // Unprovisioned merchant wallet -> 422 MERCHANT_WALLET_NOT_PROVISIONED (no paymentClient call)
        org.mockito.Mockito.clearInvocations(paymentClient);
        jdbcTemplate.update("UPDATE merchants SET wallet_account_id = NULL WHERE id = ?", merchantId);
        mockMvc.perform(post("/api/v1/merchant-payments")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, apiKey)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "chk-no-wallet")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("MERCHANT_WALLET_NOT_PROVISIONED"));

        verifyNoInteractions(paymentClient);
    }

    private static String mintToken(UUID userId, Set<RoleName> roles) {
        Instant now = Instant.now();
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_JWT_SECRET));
        return Jwts.builder()
                .issuer("payflow-enterprise")
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(15))))
                .claim("roles", roles.stream().map(Enum::name).toList())
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }
}

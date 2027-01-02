package com.payflow.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.util.HashUtils;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.security.MerchantApiKeyAuthenticationFilter;
import com.payflow.merchant.security.RoleName;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class MerchantOnboardingAndApiKeyIntegrationTest extends AbstractIntegrationTest {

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

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM settlement_payouts");
        jdbcTemplate.update("DELETE FROM webhook_endpoints");
        jdbcTemplate.update("DELETE FROM merchant_api_keys");
        jdbcTemplate.update("DELETE FROM merchants");
    }

    @Test
    void onboardingProvisionsWalletGrantsRoleAndApiKeyAuthLifecycleWorks() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID otherOwnerId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID otherWalletId = UUID.randomUUID();

        when(walletClient.provisionMerchantWallet(org.mockito.ArgumentMatchers.any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(walletId);
        when(walletClient.provisionMerchantWallet(org.mockito.ArgumentMatchers.any(UUID.class), eq(otherOwnerId), eq("INR")))
                .thenReturn(otherWalletId);

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT));
        String otherMerchantToken = mintToken(otherOwnerId, Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT));

        // Onboard merchant -> 201 Created, wallet provisioned, ROLE_MERCHANT granted
        MvcResult onboardResult = mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"PayFlow Cafe","businessCategory":"FOOD_BEV","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(ownerId.toString()))
                .andExpect(jsonPath("$.walletAccountId").value(walletId.toString()))
                .andExpect(jsonPath("$.feeBps").value(150))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();

        UUID merchantId = UUID.fromString(
                objectMapper.readTree(onboardResult.getResponse().getContentAsString()).get("id").asText());
        verify(identityRoleClient).grantMerchantRole(ownerId);

        // Duplicate onboarding -> 409 MERCHANT_ALREADY_EXISTS
        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Duplicate Cafe","businessCategory":"FOOD_BEV","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MERCHANT_ALREADY_EXISTS"));

        // Plain ROLE_USER without ROLE_MERCHANT cannot issue API keys
        mockMvc.perform(post("/api/v1/merchants/me/api-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"No role key\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // Issue API key -> plaintext returned once with pf_test_<prefix>_<secret> format
        MvcResult keyResult = mockMvc.perform(post("/api/v1/merchants/me/api-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Checkout Backend\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.apiKey").isNotEmpty())
                .andReturn();

        JsonNode keyJson = objectMapper.readTree(keyResult.getResponse().getContentAsString());
        UUID apiKeyId = UUID.fromString(keyJson.get("id").asText());
        String keyPrefix = keyJson.get("keyPrefix").asText();
        String plaintextKey = keyJson.get("apiKey").asText();
        assertThat(plaintextKey).matches("^pf_test_[0-9a-f]{8}_[0-9a-f]{32}$");
        assertThat(keyPrefix).matches("^pf_test_[0-9a-f]{8}$");

        // DB stores ONLY SHA-256 hash, never plaintext secret
        String storedHash = jdbcTemplate.queryForObject(
                "SELECT key_hash FROM merchant_api_keys WHERE id = ?", String.class, apiKeyId);
        assertThat(storedHash).isEqualTo(HashUtils.sha256Hex(plaintextKey));
        assertThat(storedHash).isNotEqualTo(plaintextKey);

        // Listing keys never returns plaintext or hash
        MvcResult listResult = mockMvc.perform(get("/api/v1/merchants/me/api-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(apiKeyId.toString()))
                .andExpect(jsonPath("$[0].keyPrefix").value(keyPrefix))
                .andReturn();
        String listBody = listResult.getResponse().getContentAsString();
        assertThat(listBody).doesNotContain(plaintextKey).doesNotContain(storedHash);

        // S2S authentication via X-API-Key succeeds and records last_used_at
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, plaintextKey))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantId").value(merchantId.toString()))
                .andExpect(jsonPath("$.apiKeyId").value(apiKeyId.toString()))
                .andExpect(jsonPath("$.ownerUserId").value(ownerId.toString()));

        Timestamp lastUsed = jdbcTemplate.queryForObject(
                "SELECT last_used_at FROM merchant_api_keys WHERE id = ?", Timestamp.class, apiKeyId);
        assertThat(lastUsed).isNotNull();

        // SR-004: second auth within 60s does not rewrite last_used_at
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, plaintextKey))
                .andExpect(status().isOk());
        Timestamp lastUsedAfterImmediateRetry = jdbcTemplate.queryForObject(
                "SELECT last_used_at FROM merchant_api_keys WHERE id = ?", Timestamp.class, apiKeyId);
        assertThat(lastUsedAfterImmediateRetry).isEqualTo(lastUsed);

        // Missing auth headers -> 401 UNAUTHORIZED; blank X-API-Key & wrong prefix -> 401 INVALID_API_KEY
        mockMvc.perform(get("/api/v1/merchants/me/api-context"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, "   "))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, "pf_live_00000000_" + "a".repeat(32)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));

        // Invalid API key -> 401 INVALID_API_KEY
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, "pf_test_00000000_" + "a".repeat(32)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));

        // Another merchant cannot revoke owner's API key -> 404
        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherMerchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Other Shop","businessCategory":"RETAIL","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isCreated());
        mockMvc.perform(delete("/api/v1/merchants/me/api-keys/" + apiKeyId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherMerchantToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("API_KEY_NOT_FOUND"));

        // Owner revokes key -> 204; subsequent S2S auth returns 401 INVALID_API_KEY
        mockMvc.perform(delete("/api/v1/merchants/me/api-keys/" + apiKeyId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, plaintextKey))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));
    }

    @Test
    void rejectsExpiredKeySuspendedMerchantAdminAuditorOnboardingAndResumesPendingMerchant() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();
        for (RoleName role : Set.of(RoleName.ROLE_ADMIN, RoleName.ROLE_AUDITOR)) {
            mockMvc.perform(post("/api/v1/merchants")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(
                                    role == RoleName.ROLE_ADMIN ? adminId : auditorId, Set.of(role)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"businessName":"Ops Co","businessCategory":"OPS","defaultCurrency":"INR"}
                                    """))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        // Simulate partial onboarding failure on grantMerchantRole -> PENDING row persisted and resumed on retry
        UUID ownerId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT));

        when(walletClient.provisionMerchantWallet(org.mockito.ArgumentMatchers.any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(walletId);
        doThrow(new com.payflow.common.exception.PayFlowException(
                org.springframework.http.HttpStatus.BAD_GATEWAY, "IDENTITY_DOWN", "Downstream Error", "502") {
        }).doNothing().when(identityRoleClient).grantMerchantRole(ownerId);

        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Resume Cafe","businessCategory":"FOOD","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isBadGateway());

        UUID pendingId = jdbcTemplate.queryForObject(
                "SELECT id FROM merchants WHERE owner_user_id = ? AND status = 'PENDING'", UUID.class, ownerId);

        doNothing().when(identityRoleClient).grantMerchantRole(ownerId);
        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Resume Cafe","businessCategory":"FOOD","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(pendingId.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Issue key, expire it in DB -> 401 INVALID_API_KEY
        MvcResult issued = mockMvc.perform(post("/api/v1/merchants/me/api-keys")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"Expiring key\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(issued.getResponse().getContentAsString());
        UUID keyId = UUID.fromString(json.get("id").asText());
        String keySecret = json.get("apiKey").asText();

        jdbcTemplate.update("UPDATE merchant_api_keys SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), keyId);
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, keySecret))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));

        // Un-expire key, suspend merchant -> 401 INVALID_API_KEY
        jdbcTemplate.update("UPDATE merchant_api_keys SET expires_at = NULL WHERE id = ?", keyId);
        jdbcTemplate.update("UPDATE merchants SET status = 'SUSPENDED' WHERE id = ?", pendingId);
        mockMvc.perform(get("/api/v1/merchants/me/api-context")
                        .header(MerchantApiKeyAuthenticationFilter.API_KEY_HEADER, keySecret))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_API_KEY"));
    }

    @Test
    void v6SchemaEnforcesMerchantWebhookAndSettlementConstraints() {
        UUID ownerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO merchants (id, owner_user_id, business_name, business_category, fee_bps, default_currency, status)
                VALUES (?, ?, 'Shop', 'RETAIL', 150, 'INR', 'ACTIVE')
                """, merchantId, ownerId);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO merchants (owner_user_id, business_name, business_category, fee_bps, default_currency, status)
                VALUES (?, 'Bad Fee', 'RETAIL', 15000, 'INR', 'ACTIVE')
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_merchants_fee_bps_range");

        jdbcTemplate.update("""
                INSERT INTO webhook_endpoints (merchant_id, url, signing_secret, subscribed_events, status)
                VALUES (?, 'https://merchant.example/webhooks', 'whsec_test_123', '["PAYMENT_SUCCEEDED"]'::jsonb, 'ACTIVE')
                """, merchantId);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO settlement_payouts (merchant_id, source_account_id, amount, currency, status)
                VALUES (?, ?, 0.0000, 'INR', 'REQUESTED')
                """, merchantId, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_settlement_payouts_amount_positive");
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

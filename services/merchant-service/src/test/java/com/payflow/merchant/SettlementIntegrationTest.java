package com.payflow.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.merchant.integration.HttpPaymentOrchestrationClient;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.integration.MerchantWalletClient.AccountSnapshot;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingPayload;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingResponse;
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
class SettlementIntegrationTest extends AbstractIntegrationTest {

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
    void approveAndPaidLifecycleAndRbacEnforced() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID settlementSystemId = UUID.randomUUID();
        UUID settlementJournalId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);
        when(walletClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-M", ownerId, UUID.randomUUID(), "MERCHANT", "INR",
                new BigDecimal("1000.0000"), "ACTIVE", 0L, now));
        when(walletClient.getSystemAccount("SYSTEM_SETTLEMENT", "INR")).thenReturn(new AccountSnapshot(
                settlementSystemId, "PFW-SET", null, null, "SYSTEM_SETTLEMENT", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload p = inv.getArgument(0);
            return new JournalPostingResponse(settlementJournalId, p.referenceCode(), p.txType(), p.currency(), now);
        });

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_MERCHANT));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));

        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Payout Cafe","businessCategory":"FOOD","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isCreated());

        // Exceeds balance (1000.01 > 1000.00) -> 422 INSUFFICIENT_FUNDS
        mockMvc.perform(post("/api/v1/merchants/me/settlements")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "stl-over-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1000.01,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"));

        // Request 400.00 settlement -> 201 REQUESTED
        MvcResult created = mockMvc.perform(post("/api/v1/merchants/me/settlements")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "stl-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":400.00,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.journalId").value(settlementJournalId.toString()))
                .andReturn();
        UUID settlementId = UUID.fromString(
                objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText());

        // Merchant lists own settlements
        mockMvc.perform(get("/api/v1/merchants/me/settlements")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(settlementId.toString()));

        // Merchant CANNOT decide payout -> 403 FORBIDDEN_OPERATION
        mockMvc.perform(patch("/api/v1/admin/settlements/" + settlementId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // Admin approves -> APPROVED
        mockMvc.perform(patch("/api/v1/admin/settlements/" + settlementId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.reviewedBy").value(adminId.toString()));

        // PAID requires bank reference -> 422
        mockMvc.perform(patch("/api/v1/admin/settlements/" + settlementId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"PAID\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("BANK_REFERENCE_REQUIRED"));

        // Admin marks PAID with bank reference -> PAID
        mockMvc.perform(patch("/api/v1/admin/settlements/" + settlementId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"PAID\",\"bankReference\":\"UTR99887766\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.bankReference").value("UTR99887766"));
    }

    @Test
    void rejectingSettlementPostsCompensatingReversalJournalBackToMerchantWallet() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID settlementSystemId = UUID.randomUUID();
        UUID settlementJournalId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);
        when(walletClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-M", ownerId, UUID.randomUUID(), "MERCHANT", "INR",
                new BigDecimal("1000.0000"), "ACTIVE", 0L, now));
        when(walletClient.getSystemAccount("SYSTEM_SETTLEMENT", "INR")).thenReturn(new AccountSnapshot(
                settlementSystemId, "PFW-SET", null, null, "SYSTEM_SETTLEMENT", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload p = inv.getArgument(0);
            UUID jid = "SETTLEMENT".equals(p.txType()) ? settlementJournalId : UUID.randomUUID();
            return new JournalPostingResponse(jid, p.referenceCode(), p.txType(), p.currency(), now);
        });

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_MERCHANT));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));

        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"businessName":"Reject Cafe","businessCategory":"FOOD","defaultCurrency":"INR"}
                                """))
                .andExpect(status().isCreated());

        MvcResult created = mockMvc.perform(post("/api/v1/merchants/me/settlements")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "stl-rej-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":300.00,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID settlementId = UUID.fromString(
                objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText());

        // Rejecting posts REVERSAL journal debiting SYSTEM_SETTLEMENT and crediting merchant wallet
        mockMvc.perform(patch("/api/v1/admin/settlements/" + settlementId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REJECTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.reviewedBy").value(adminId.toString()));

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletClient, times(2)).postJournal(captor.capture());

        JournalPostingPayload debit = captor.getAllValues().get(0);
        assertThat(debit.txType()).isEqualTo("SETTLEMENT");
        assertThat(debit.legs()).containsExactly(
                new JournalPostingPayload.Leg(merchantWalletId, "DEBIT", new BigDecimal("300.0000")),
                new JournalPostingPayload.Leg(settlementSystemId, "CREDIT", new BigDecimal("300.0000"))
        );

        JournalPostingPayload reversal = captor.getAllValues().get(1);
        assertThat(reversal.txType()).isEqualTo("REVERSAL");
        assertThat(reversal.originalJournalId()).isEqualTo(settlementJournalId);
        assertThat(reversal.legs()).containsExactly(
                new JournalPostingPayload.Leg(settlementSystemId, "DEBIT", new BigDecimal("300.0000")),
                new JournalPostingPayload.Leg(merchantWalletId, "CREDIT", new BigDecimal("300.0000"))
        );

        // Deciding an already REJECTED payout returns 409 INVALID_SETTLEMENT_STATUS_TRANSITION
        mockMvc.perform(patch("/api/v1/admin/settlements/" + settlementId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_SETTLEMENT_STATUS_TRANSITION"));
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

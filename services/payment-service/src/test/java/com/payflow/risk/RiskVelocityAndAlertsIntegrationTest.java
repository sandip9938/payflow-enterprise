package com.payflow.risk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.payment.integration.KycLimitsClient;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "payflow.fees.p2p-percent=0.00",
        "payflow.fees.p2p-flat-fee=0.00",
        "payflow.risk.daily-window=PT24H",
        "payflow.risk.burst-max-transfers=5",
        "payflow.risk.burst-window=PT60S",
        "payflow.risk.block-on-burst=false"
})
class RiskVelocityAndAlertsIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WalletLedgerClient walletLedgerClient;

    @MockitoBean
    private KycLimitsClient kycLimitsClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM audit_logs");
        jdbcTemplate.update("DELETE FROM risk_alerts");
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void exceedingRollingDailyKycCapBlocksTransferAndPersistsRiskAlert() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        Instant now = Instant.now();

        stubAccountsAndJournal(aliceId, bobId, aliceWallet, bobWallet, now);
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(new KycLimitsSnapshot(
                aliceId, "TIER_0", "UNVERIFIED",
                new BigDecimal("1000.00"), new BigDecimal("500.00"), new BigDecimal("5000.00")));

        // Seed an old transfer outside the 24h rolling window and a FAILED transfer -> both must be ignored
        jdbcTemplate.update(
                """
                INSERT INTO payments (
                    id, external_ref, payment_type, source_account_id, destination_account_id,
                    journal_id, amount, fee_amount, currency, status, initiated_by, created_at, updated_at
                ) VALUES (?, 'PAY-OLD-1', 'P2P_TRANSFER', ?, ?, ?, 400.0000, 0.0000, 'INR', 'SUCCEEDED', ?, ?, ?)
                """,
                UUID.randomUUID(), aliceWallet, bobWallet, UUID.randomUUID(), aliceId,
                Timestamp.from(now.minus(Duration.ofHours(25))), Timestamp.from(now.minus(Duration.ofHours(25))));
        jdbcTemplate.update(
                """
                INSERT INTO payments (
                    id, external_ref, payment_type, source_account_id, destination_account_id,
                    journal_id, amount, fee_amount, currency, status, initiated_by, created_at, updated_at
                ) VALUES (?, 'PAY-FAIL-1', 'P2P_TRANSFER', ?, ?, NULL, 400.0000, 0.0000, 'INR', 'FAILED', ?, ?, ?)
                """,
                UUID.randomUUID(), aliceWallet, bobWallet, aliceId,
                Timestamp.from(now.minus(Duration.ofMinutes(10))), Timestamp.from(now.minus(Duration.ofMinutes(10))));

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));

        // 1. Transfer of 300.00 succeeds (rolling 24h spend = 300.00 <= 500.00)
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "risk-daily-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody(aliceWallet, bobWallet, "300.00")))
                .andExpect(status().isCreated());

        // 2. Transfer of 250.00 breaches cap (300 + 250 = 550 > 500) -> 422 + HIGH risk alert persisted
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "risk-daily-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody(aliceWallet, bobWallet, "250.00")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("DAILY_LIMIT_EXCEEDED"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM risk_alerts WHERE user_id = ? AND rule_code = 'DAILY_LIMIT_EXCEEDED' AND severity = 'HIGH' AND status = 'OPEN'",
                Integer.class, aliceId))
                .isEqualTo(1);
    }

    @Test
    void sixthTransferWithinSixtySecondsCreatesBurstAlertForAdminReview() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        Instant now = Instant.now();

        stubAccountsAndJournal(aliceId, bobId, aliceWallet, bobWallet, now);
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(new KycLimitsSnapshot(
                aliceId, "TIER_1", "VERIFIED",
                new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00")));

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));

        // First 5 transfers within 60s -> no burst alert
        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(post("/api/v1/transfers")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                            .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "risk-burst-00" + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(transferBody(aliceWallet, bobWallet, "10.00")))
                    .andExpect(status().isCreated());
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM risk_alerts WHERE rule_code = 'VELOCITY_BURST'", Integer.class))
                .isZero();

        // 6th transfer within 60s -> succeeds and creates MEDIUM VELOCITY_BURST alert
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "risk-burst-006")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody(aliceWallet, bobWallet, "10.00")))
                .andExpect(status().isCreated());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM risk_alerts WHERE user_id = ? AND rule_code = 'VELOCITY_BURST' AND severity = 'MEDIUM' AND status = 'OPEN'",
                Integer.class, aliceId))
                .isEqualTo(1);
    }

    @Test
    void adminResolvesRiskAlertsAuditorIsReadOnlyAndUsersAreForbidden() throws Exception {
        UUID subjectUserId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();
        UUID alertId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO risk_alerts (id, user_id, rule_code, severity, status, details, created_at)
                VALUES (?, ?, 'VELOCITY_BURST', 'MEDIUM', 'OPEN', CAST('{"recentTransferCount":5}' AS jsonb), NOW())
                """,
                alertId, subjectUserId);

        String userToken = mintToken(subjectUserId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_MERCHANT));
        String auditorToken = mintToken(auditorId, Set.of(RoleName.ROLE_AUDITOR));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));

        // USER & MERCHANT -> 403 on GET and PATCH
        for (String token : List.of(userToken, merchantToken)) {
            mockMvc.perform(get("/api/v1/admin/risk-alerts")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
            mockMvc.perform(patch("/api/v1/admin/risk-alerts/{id}", alertId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"RESOLVED_SAFE\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        // AUDITOR -> read-only (200 on GET, 403 on PATCH)
        mockMvc.perform(get("/api/v1/admin/risk-alerts")
                        .param("status", "OPEN")
                        .param("ruleCode", "VELOCITY_BURST")
                        .param("userId", subjectUserId.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(alertId.toString()))
                .andExpect(jsonPath("$.content[0].status").value("OPEN"));

        mockMvc.perform(patch("/api/v1/admin/risk-alerts/{id}", alertId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED_SAFE\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // ADMIN -> cannot resolve to OPEN (422)
        mockMvc.perform(patch("/api/v1/admin/risk-alerts/{id}", alertId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"OPEN\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_RISK_ALERT_STATUS"));

        // ADMIN -> resolves to RESOLVED_SAFE (200) and writes immutable audit_logs row
        mockMvc.perform(patch("/api/v1/admin/risk-alerts/{id}", alertId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED_SAFE\",\"note\":\"Verified legitimate batch\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED_SAFE"))
                .andExpect(jsonPath("$.reviewedBy").value(adminId.toString()))
                .andExpect(jsonPath("$.reviewedAt").isNotEmpty());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'RISK_ALERT_RESOLVED' AND entity_id = ?",
                Integer.class, alertId))
                .isEqualTo(1);

        // ADMIN -> double resolution rejected with 409
        mockMvc.perform(patch("/api/v1/admin/risk-alerts/{id}", alertId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CONFIRMED_FRAUD\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("RISK_ALERT_ALREADY_RESOLVED"));

        // ADMIN -> missing alert ID returns 404
        mockMvc.perform(patch("/api/v1/admin/risk-alerts/{id}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CONFIRMED_FRAUD\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RISK_ALERT_NOT_FOUND"));

        // DB constraint chk_risk_alerts_reviewed enforces OPEN rows have null reviewed_by/reviewed_at
        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO risk_alerts (id, user_id, rule_code, severity, status, reviewed_by, created_at)
                VALUES (?, ?, 'VELOCITY_BURST', 'LOW', 'OPEN', ?, NOW())
                """,
                UUID.randomUUID(), subjectUserId, adminId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_risk_alerts_reviewed");
    }

    private void stubAccountsAndJournal(UUID aliceId, UUID bobId, UUID aliceWallet, UUID bobWallet, Instant now) {
        when(walletLedgerClient.getAccount(aliceWallet)).thenReturn(new AccountSnapshot(
                aliceWallet, "PFW-A", aliceId, null, "PERSONAL", "INR",
                new BigDecimal("10000.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getAccount(bobWallet)).thenReturn(new AccountSnapshot(
                bobWallet, "PFW-B", bobId, null, "PERSONAL", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload p = inv.getArgument(0);
            return new JournalPostingResponse(
                    UUID.randomUUID(), p.referenceCode(), p.txType(), p.currency(), now, List.of());
        });
    }

    private static String transferBody(UUID src, UUID dst, String amount) {
        return """
                {"sourceAccountId":"%s","destinationAccountId":"%s","amount":%s,"currency":"INR"}
                """.formatted(src, dst, amount);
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

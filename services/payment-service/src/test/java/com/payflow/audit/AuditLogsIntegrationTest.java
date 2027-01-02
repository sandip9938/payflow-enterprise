package com.payflow.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.audit.service.AuditService;
import com.payflow.common.audit.AuditMetadataMasker;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.payment.config.InternalPaymentWebMvcConfig;
import com.payflow.payment.security.RoleName;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class AuditLogsIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final String TEST_INTERNAL_TOKEN = "payflow-test-only-internal-service-token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditService auditService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        MDC.remove(CorrelationIdFilter.MDC_KEY);
        jdbcTemplate.update("DELETE FROM audit_logs");
    }

    @Test
    void auditServicePersistsCorrelationIdFromMdcAndMasksSecrets() {
        UUID actorId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-audit-001");

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("fromStatus", "ACTIVE");
        metadata.put("toStatus", "FROZEN");
        metadata.put("reason", "Chargeback spike");
        metadata.put("apiKey", "pf_live_supersecret");
        metadata.put("password", "hunter2");
        metadata.put("signing_secret", "whsec_secret");

        var saved = auditService.record(
                actorId, "ROLE_ADMIN", "ACCOUNT_STATUS_UPDATED", "ACCOUNT", entityId, "10.0.0.1", metadata);

        assertThat(saved.getCorrelationId()).isEqualTo("corr-audit-001");
        assertThat(saved.getMetadata())
                .contains("Chargeback spike")
                .contains(AuditMetadataMasker.REDACTED)
                .doesNotContain("pf_live_supersecret")
                .doesNotContain("hunter2")
                .doesNotContain("whsec_secret");
    }

    @Test
    void internalAuditIngestionEnforcesTokenMasksSecretsAndAdminQueryEnforcesReadOnlyRbac() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();

        String body = """
                {
                  "actorUserId": "%s",
                  "actorRole": "ROLE_ADMIN",
                  "action": "KYC_DECISION_RECORDED",
                  "entityType": "KYC_PROFILE",
                  "entityId": "%s",
                  "correlationId": "corr-kyc-99",
                  "metadata": {
                    "tier": "TIER_1",
                    "documentNumber": "ABCDE1234F",
                    "accessToken": "eyJ.secret.token"
                  }
                }
                """.formatted(adminId, entityId);

        // Missing internal token -> 401
        mockMvc.perform(post("/internal/v1/audit-logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        // Valid internal token -> 202 and secrets masked in PostgreSQL
        mockMvc.perform(post("/internal/v1/audit-logs")
                        .header(InternalPaymentWebMvcConfig.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.correlationId").value("corr-kyc-99"));

        String storedMetadata = jdbcTemplate.queryForObject(
                "SELECT metadata::text FROM audit_logs WHERE entity_id = ?", String.class, entityId);
        assertThat(storedMetadata)
                .contains("TIER_1")
                .contains(AuditMetadataMasker.REDACTED)
                .doesNotContain("ABCDE1234F")
                .doesNotContain("eyJ.secret.token");

        // USER & MERCHANT -> 403 FORBIDDEN_OPERATION
        for (RoleName role : List.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT)) {
            String token = mintToken(role == RoleName.ROLE_USER ? userId : merchantId, Set.of(role));
            mockMvc.perform(get("/api/v1/admin/audit-logs")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        // AUDITOR & ADMIN -> 200 OK with filters
        for (RoleName role : List.of(RoleName.ROLE_AUDITOR, RoleName.ROLE_ADMIN)) {
            String token = mintToken(role == RoleName.ROLE_AUDITOR ? auditorId : adminId, Set.of(role));
            mockMvc.perform(get("/api/v1/admin/audit-logs")
                            .param("action", "KYC_DECISION_RECORDED")
                            .param("entityType", "KYC_PROFILE")
                            .param("entityId", entityId.toString())
                            .param("actorUserId", adminId.toString())
                            .param("correlationId", "corr-kyc-99")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].action").value("KYC_DECISION_RECORDED"))
                    .andExpect(jsonPath("$.content[0].correlationId").value("corr-kyc-99"));
        }

        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));

        // Invalid date range -> 422
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("from", "2027-02-01T00:00:00Z")
                        .param("to", "2027-01-01T00:00:00Z")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        // Pagination bounds -> 400 VALIDATION_FAILED on negative page / zero size, capped at 100
        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("page", "-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("size", "0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/admin/audit-logs")
                        .param("size", "250")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));

        // Strictly read-only: no write HTTP methods exist on /api/v1/admin/audit-logs
        mockMvc.perform(post("/api/v1/admin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(put("/api/v1/admin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(patch("/api/v1/admin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/api/v1/admin/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isMethodNotAllowed());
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

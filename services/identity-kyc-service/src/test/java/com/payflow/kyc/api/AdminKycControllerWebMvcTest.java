package com.payflow.kyc.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.config.SecurityConfig;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.security.JwtTokenService;
import com.payflow.identity.security.ProblemDetailAccessDeniedHandler;
import com.payflow.identity.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.kyc.domain.KycDocumentType;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import com.payflow.kyc.service.KycService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AdminKycController.class)
@Import({
        AdminKycControllerWebMvcTest.FixedClockConfig.class,
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise",
        "payflow.security.jwt.access-token-ttl=PT15M",
        "payflow.security.refresh-token.ttl=P7D"
})
class AdminKycControllerWebMvcTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T15:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private KycService kycService;

    @Test
    void decideKycEnforcesAdminOnlyRbac() throws Exception {
        UUID kycId = UUID.randomUUID();
        String url = "/api/v1/admin/kyc/" + kycId + "/decision";
        String body = objectMapper.writeValueAsString(Map.of("decision", "APPROVED"));

        mockMvc.perform(patch(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        for (RoleName role : Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT, RoleName.ROLE_AUDITOR)) {
            String token = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(role));
            mockMvc.perform(patch(url)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        verifyNoInteractions(kycService);
    }

    @Test
    void decideKycReturns200ForAdminApproval() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID kycId = UUID.randomUUID();
        String adminToken = jwtTokenService.generateAccessToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        AdminKycProfileResponse response = new AdminKycProfileResponse(
                kycId,
                userId,
                KycTier.TIER_2,
                KycStatus.APPROVED,
                KycDocumentType.PASSPORT,
                "9876",
                adminId,
                FIXED_NOW,
                null,
                FIXED_NOW,
                FIXED_NOW,
                new KycLimitsResponse(
                        new BigDecimal("200000.0000"),
                        new BigDecimal("1000000.0000"),
                        new BigDecimal("500000.0000"))
        );
        when(kycService.decideKyc(eq(adminId), eq(kycId), any(KycDecisionRequest.class))).thenReturn(response);

        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "APPROVED",
                                "tier", "TIER_2"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(kycId.toString()))
                .andExpect(jsonPath("$.tier").value("TIER_2"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.verifiedBy").value(adminId.toString()))
                .andExpect(jsonPath("$.verifiedAt").value(FIXED_NOW.toString()))
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(200000.0000));

        verify(kycService).decideKyc(
                eq(adminId),
                eq(kycId),
                eq(new KycDecisionRequest(KycStatus.APPROVED, KycTier.TIER_2, null)));
    }

    @Test
    void decideKycValidatesDecisionCrossFieldRulesWith400ProblemDetail() throws Exception {
        String adminToken = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN));
        String url = "/api/v1/admin/kyc/" + UUID.randomUUID() + "/decision";

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("decision")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "PENDING"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("decision")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "rejectionReason", "   "
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rejectionReason")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "tier", "TIER_1",
                                "rejectionReason", "Expired document"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("tier")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "APPROVED",
                                "tier", "TIER_0",
                                "rejectionReason", "Should not be present"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("tier")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rejectionReason")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "REJECTED",
                                "rejectionReason", "x".repeat(501)
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rejectionReason")));

        mockMvc.perform(patch("/api/v1/admin/kyc/not-a-uuid/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "APPROVED"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"UNKNOWN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));

        verifyNoInteractions(kycService);
    }

    @Test
    void decideKycTranslatesConflictNotFoundAndForbiddenExceptions() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID kycId = UUID.randomUUID();
        String adminToken = jwtTokenService.generateAccessToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String url = "/api/v1/admin/kyc/" + kycId + "/decision";
        String body = objectMapper.writeValueAsString(Map.of("decision", "APPROVED"));

        when(kycService.decideKyc(eq(adminId), eq(kycId), any(KycDecisionRequest.class)))
                .thenThrow(new InvalidStateTransitionException(
                        "KYC_ALREADY_FINALIZED",
                        "KYC Already Finalized",
                        "Cannot transition KYC profile from APPROVED to APPROVED."));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("KYC_ALREADY_FINALIZED"));

        when(kycService.decideKyc(eq(adminId), eq(kycId), any(KycDecisionRequest.class)))
                .thenThrow(new ResourceNotFoundException("KYC_PROFILE_NOT_FOUND", "KYC profile was not found."));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("KYC_PROFILE_NOT_FOUND"));

        when(kycService.decideKyc(eq(adminId), eq(kycId), any(KycDecisionRequest.class)))
                .thenThrow(new ForbiddenOperationException(
                        "KYC_SELF_REVIEW_FORBIDDEN",
                        "Self-Review Not Allowed",
                        "Administrators cannot review their own KYC submission."));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("KYC_SELF_REVIEW_FORBIDDEN"));
    }

    @Test
    void decisionRequestToStringOmitsFreeTextRejectionReason() {
        KycDecisionRequest request = new KycDecisionRequest(
                KycStatus.REJECTED, null, "Contains sensitive reviewer note");
        assertThat(request.toString()).doesNotContain("Contains sensitive reviewer note");
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}

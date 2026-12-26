package com.payflow.kyc.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.config.SecurityConfig;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.GlobalExceptionHandler;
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

@WebMvcTest(controllers = KycController.class)
@Import({
        KycControllerWebMvcTest.FixedClockConfig.class,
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
class KycControllerWebMvcTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private KycService kycService;

    @Test
    void submitKycReturns201ForUserAndMerchantAndNeverExposesFullDocumentNumber() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID kycId = UUID.randomUUID();
        String userToken = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_USER));
        KycProfileResponse response = sampleResponse(kycId, userId, KycTier.TIER_0, KycStatus.PENDING, "7890");
        when(kycService.submitKyc(eq(userId), any(KycSubmissionRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "documentType", "NATIONAL_ID",
                                "documentNumber", "1234-5678-7890"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(kycId.toString()))
                .andExpect(jsonPath("$.tier").value("TIER_0"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.documentType").value("NATIONAL_ID"))
                .andExpect(jsonPath("$.documentLast4").value("7890"))
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(1000.0000))
                .andExpect(content().string(not(containsString("1234-5678-7890"))));

        verify(kycService).submitKyc(eq(userId), eq(new KycSubmissionRequest(KycDocumentType.NATIONAL_ID, "1234-5678-7890")));
    }

    @Test
    void submitKycReturns400ForInvalidFieldsWithoutEchoingRawDocumentNumber() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_USER));
        String badDoc = "SECRET<script>";

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "documentNumber", badDoc
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("documentType")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("documentNumber")))
                .andExpect(content().string(not(containsString(badDoc))));

        verifyNoInteractions(kycService);
    }

    @Test
    void submitKycReturns409ProblemDetailOnDuplicatePending() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_MERCHANT));
        when(kycService.submitKyc(eq(userId), any(KycSubmissionRequest.class)))
                .thenThrow(new ConflictException(
                        "KYC_SUBMISSION_PENDING",
                        "KYC Submission Pending",
                        "A KYC submission is already pending review."));

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "documentType", "PASSPORT",
                                "documentNumber", "A12345678"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("KYC_SUBMISSION_PENDING"));
    }

    @Test
    void getMyKycReturns200AndRequiresUserOrMerchantRole() throws Exception {
        UUID userId = UUID.randomUUID();
        String merchantToken = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_MERCHANT));
        String auditorToken = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_AUDITOR));
        String adminToken = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN));
        KycProfileResponse response = new KycProfileResponse(
                null,
                userId,
                KycTier.TIER_0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                new KycLimitsResponse(
                        new BigDecimal("1000.0000"),
                        new BigDecimal("2000.0000"),
                        new BigDecimal("5000.0000"))
        );
        when(kycService.getMyKyc(userId)).thenReturn(response);

        mockMvc.perform(get("/api/v1/kyc/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/kyc/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "documentType", "PASSPORT",
                                "documentNumber", "A12345678"
                        ))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        mockMvc.perform(get("/api/v1/kyc/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.tier").value("TIER_0"))
                .andExpect(jsonPath("$.limits.maxDailyTransfer").value(2000.0000));
    }

    private static KycProfileResponse sampleResponse(
            UUID kycId,
            UUID userId,
            KycTier tier,
            KycStatus status,
            String last4
    ) {
        return new KycProfileResponse(
                kycId,
                userId,
                tier,
                status,
                KycDocumentType.NATIONAL_ID,
                last4,
                null,
                null,
                FIXED_NOW,
                FIXED_NOW,
                new KycLimitsResponse(
                        new BigDecimal("1000.0000"),
                        new BigDecimal("2000.0000"),
                        new BigDecimal("5000.0000"))
        );
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}

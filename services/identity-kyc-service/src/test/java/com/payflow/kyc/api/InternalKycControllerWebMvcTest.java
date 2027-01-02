package com.payflow.kyc.api;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.common.config.SecurityConfig;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.security.JwtTokenService;
import com.payflow.identity.security.ProblemDetailAccessDeniedHandler;
import com.payflow.identity.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.kyc.config.InternalKycWebMvcConfig;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import com.payflow.kyc.service.KycService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = InternalKycController.class)
@ContextConfiguration(classes = {
        InternalKycController.class,
        InternalKycWebMvcConfig.class,
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class,
        InternalKycControllerWebMvcTest.TestConfig.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise",
        "payflow.security.jwt.access-token-ttl=PT15M",
        "payflow.security.refresh-token.ttl=P7D",
        "payflow.wallet-ledger.internal-service-token=payflow-unit-internal-token"
})
class InternalKycControllerWebMvcTest {

    private static final String TEST_TOKEN = "payflow-unit-internal-token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private KycService kycService;

    @Test
    void enforcesInternalTokenAndReturnsLimitsEvenWhenInvalidBearerAttached() throws Exception {
        UUID userId = UUID.randomUUID();
        String url = "/internal/v1/kyc/" + userId + "/limits";

        mockMvc.perform(get(url))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        String userJwt = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_ADMIN));
        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + userJwt))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        verifyNoInteractions(kycService);

        KycProfileResponse profile = new KycProfileResponse(
                UUID.randomUUID(), userId, KycTier.TIER_1, KycStatus.APPROVED, null, null, null, null, null, null,
                new KycLimitsResponse(
                        new BigDecimal("25000.00"),
                        new BigDecimal("100000.00"),
                        new BigDecimal("100000.00")));
        when(kycService.getMyKyc(userId)).thenReturn(profile);

        mockMvc.perform(get(url)
                        .header(InternalKycWebMvcConfig.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.tier").value("TIER_1"))
                .andExpect(jsonPath("$.maxSingleDeposit").value(100000.0));
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2027-01-02T10:00:00Z"), ZoneOffset.UTC);
        }
    }
}

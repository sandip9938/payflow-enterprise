package com.payflow.payment.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.payment.config.SecurityConfig;
import com.payflow.payment.security.JwtTokenVerifier;
import com.payflow.payment.security.ProblemDetailAccessDeniedHandler;
import com.payflow.payment.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.payment.service.PaymentHttpResult;
import com.payflow.payment.service.PaymentQueryService;
import com.payflow.payment.service.PaymentService;
import com.payflow.payment.service.RefundService;
import com.payflow.payment.service.TransferService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PaymentController.class)
@ContextConfiguration(classes = {
        PaymentController.class,
        PaymentControllerWebMvcTest.FixedClockConfig.class,
        SecurityConfig.class,
        JwtTokenVerifier.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise"
})
class PaymentControllerWebMvcTest {

    private static final String TEST_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T10:30:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PaymentService paymentService;

    @MockitoBean
    private TransferService transferService;

    @MockitoBean
    private PaymentQueryService paymentQueryService;

    @MockitoBean
    private RefundService refundService;

    @Test
    void enforcesAuthRbacAndAmountScaleValidation() throws Exception {
        UUID walletId = UUID.randomUUID();
        String validBody = """
                {"accountId":"%s","amount":100.50,"currency":"INR"}
                """.formatted(walletId);

        mockMvc.perform(post("/api/v1/payments/deposits")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        for (RoleName role : Set.of(RoleName.ROLE_MERCHANT, RoleName.ROLE_AUDITOR)) {
            mockMvc.perform(post("/api/v1/payments/deposits")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(role)))
                            .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "idem-key-1234")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validBody))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        // Excess decimal scale (10.123) rejected cleanly with 400
        String badScale = """
                {"accountId":"%s","amount":10.123,"currency":"INR"}
                """.formatted(walletId);
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "idem-key-1234")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badScale))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        verifyNoInteractions(paymentService);

        UUID userId = UUID.randomUUID();
        when(paymentService.deposit(eq(userId), eq(Set.of(RoleName.ROLE_USER)), eq("idem-key-1234"), any()))
                .thenReturn(new PaymentHttpResult(201, "{\"status\":\"SUCCEEDED\"}"));

        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(userId, Set.of(RoleName.ROLE_USER)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "idem-key-1234")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
    }

    @Test
    void enforcesAuthRbacAndValidationOnTransferAndHistoryEndpoints() throws Exception {
        UUID src = UUID.randomUUID();
        UUID dst = UUID.randomUUID();
        String transferBody = """
                {"sourceAccountId":"%s","destinationAccountId":"%s","amount":50.00,"currency":"INR"}
                """.formatted(src, dst);

        mockMvc.perform(post("/api/v1/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_AUDITOR)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-key-1234")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-key-1234")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-key-1234")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + src + "\",\"destinationAccountId\":\"" + dst
                                + "\",\"amount\":10.123,\"currency\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        verifyNoInteractions(transferService);

        mockMvc.perform(get("/api/v1/payments"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER)))
                        .param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER)))
                        .param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        verifyNoInteractions(paymentQueryService);

        mockMvc.perform(get("/api/v1/payments/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());

        UUID merchantId = UUID.randomUUID();
        when(transferService.transfer(eq(merchantId), eq(Set.of(RoleName.ROLE_MERCHANT)), eq("trf-key-1234"), any()))
                .thenReturn(new PaymentHttpResult(201, "{\"status\":\"SUCCEEDED\"}"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(merchantId, Set.of(RoleName.ROLE_MERCHANT)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-key-1234")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transferBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        UUID paymentId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-deny-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        verifyNoInteractions(refundService);
    }

    private static String mintToken(UUID userId, Set<RoleName> roles) {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_SECRET));
        return Jwts.builder()
                .issuer("payflow-enterprise")
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(FIXED_NOW))
                .expiration(Date.from(FIXED_NOW.plus(Duration.ofMinutes(15))))
                .claim("roles", roles.stream().map(Enum::name).toList())
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}

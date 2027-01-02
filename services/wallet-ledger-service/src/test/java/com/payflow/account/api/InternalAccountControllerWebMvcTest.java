package com.payflow.account.api;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.config.InternalWebMvcConfig;
import com.payflow.account.config.SecurityConfig;
import com.payflow.account.domain.Account;
import com.payflow.account.security.JwtTokenVerifier;
import com.payflow.account.security.ProblemDetailAccessDeniedHandler;
import com.payflow.account.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.account.service.AccountProvisioningResult;
import com.payflow.account.service.AccountService;
import com.payflow.account.service.InternalSecurityProperties;
import com.payflow.account.service.InternalServiceTokenVerifier;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InternalAccountController.class)
@ContextConfiguration(classes = {
        InternalAccountController.class,
        InternalWebMvcConfig.class,
        SecurityConfig.class,
        JwtTokenVerifier.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class,
        InternalAccountControllerWebMvcTest.TestSecurityConfig.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise"
})
class InternalAccountControllerWebMvcTest {

    private static final String TEST_TOKEN = "payflow-unit-internal-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountService accountService;

    @TestConfiguration
    static class TestSecurityConfig {
        @Bean
        InternalServiceTokenVerifier internalServiceTokenVerifier() {
            return new InternalServiceTokenVerifier(new InternalSecurityProperties(TEST_TOKEN));
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Test
    void returnsCreatedOnFirstProvisionAndOkOnIdempotentReplay() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account account = Account.createPersonal("PFW-P-0123456789ABCDEF", ownerId, "INR");
        ReflectionTestUtils.setField(account, "id", accountId);
        ReflectionTestUtils.setField(account, "version", 0L);

        when(accountService.provisionPersonalWallet(eq(ownerId), eq("INR")))
                .thenReturn(new AccountProvisioningResult(account, true))
                .thenReturn(new AccountProvisioningResult(account, false));

        String body = """
                {"ownerUserId":"%s","currency":"INR"}
                """.formatted(ownerId);

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(accountId.toString()))
                .andExpect(jsonPath("$.accountNumber").value("PFW-P-0123456789ABCDEF"))
                .andExpect(jsonPath("$.ownerUserId").value(ownerId.toString()))
                .andExpect(jsonPath("$.accountType").value("PERSONAL"))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.balance").value(0.0))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(0));

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(accountId.toString()));
    }

    @Test
    void rejectsMissingOrInvalidInternalTokenWithUnauthorized() throws Exception {
        String body = """
                {"ownerUserId":"%s","currency":"INR"}
                """.formatted(UUID.randomUUID());

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-missing-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-missing-token"))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").value("corr-missing-token"));

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        verifyNoInteractions(accountService);
    }

    @Test
    void rejectsMissingTokenWithMalformedJsonBeforeBodyParsing() throws Exception {
        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-malformed-unauth")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-malformed-unauth"))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").value("corr-malformed-unauth"));

        verifyNoInteractions(accountService);
    }

    @Test
    void rejectsInvalidTokenWithInvalidDtoBeforeValidation() throws Exception {
        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, "wrong-token")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-invalid-dto-unauth")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ownerUserId":null,"currency":"inr"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-invalid-dto-unauth"))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").value("corr-invalid-dto-unauth"));

        verifyNoInteractions(accountService);
    }

    @Test
    void rejectsInvalidCurrencyWithBadRequestWhenAuthenticated() throws Exception {
        String body = """
                {"ownerUserId":"%s","currency":"inr"}
                """.formatted(UUID.randomUUID());

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    @Test
    void listsAccountsByOwnerWhenAuthenticated() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account account = Account.createPersonal("PFW-P-0123456789ABCDEF", ownerId, "INR");
        ReflectionTestUtils.setField(account, "id", accountId);
        ReflectionTestUtils.setField(account, "version", 0L);

        when(accountService.listAccountsForUser(ownerId)).thenReturn(List.of(account));

        mockMvc.perform(get("/internal/v1/accounts")
                        .param("ownerUserId", ownerId.toString()))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/internal/v1/accounts")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .param("ownerUserId", ownerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(accountId.toString()))
                .andExpect(jsonPath("$[0].ownerUserId").value(ownerId.toString()));
    }

    @Test
    void provisionsMerchantWalletIdempotentlyWhenAuthenticated() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account account = Account.createMerchant("PFW-M-0123456789ABCDEF", merchantId, ownerId, "INR");
        ReflectionTestUtils.setField(account, "id", accountId);
        ReflectionTestUtils.setField(account, "version", 0L);

        when(accountService.provisionMerchantWallet(merchantId, ownerId, "INR"))
                .thenReturn(new AccountProvisioningResult(account, true))
                .thenReturn(new AccountProvisioningResult(account, false));

        String body = """
                {"merchantId":"%s","ownerUserId":"%s","currency":"INR"}
                """.formatted(merchantId, ownerId);

        mockMvc.perform(post("/internal/v1/accounts/merchant")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(accountId.toString()))
                .andExpect(jsonPath("$.merchantId").value(merchantId.toString()))
                .andExpect(jsonPath("$.accountType").value("MERCHANT"));

        mockMvc.perform(post("/internal/v1/accounts/merchant")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(accountId.toString()));
    }
}

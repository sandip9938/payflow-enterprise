package com.payflow.account.api;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.domain.Account;
import com.payflow.account.service.AccountProvisioningResult;
import com.payflow.account.service.AccountService;
import com.payflow.account.service.InternalSecurityProperties;
import com.payflow.account.service.InternalServiceTokenVerifier;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InternalAccountController.class)
@ContextConfiguration(classes = {
        InternalAccountController.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class,
        InternalAccountControllerWebMvcTest.TestSecurityConfig.class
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
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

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
    void rejectsInvalidCurrencyWithBadRequest() throws Exception {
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
}

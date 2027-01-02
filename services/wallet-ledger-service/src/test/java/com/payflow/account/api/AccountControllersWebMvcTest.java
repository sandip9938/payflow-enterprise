package com.payflow.account.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.account.config.SecurityConfig;
import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.security.JwtTokenVerifier;
import com.payflow.account.security.ProblemDetailAccessDeniedHandler;
import com.payflow.account.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.account.security.RoleName;
import com.payflow.account.service.AccountService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.CorrelationIdFilter;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {AccountController.class, AdminAccountController.class})
@ContextConfiguration(classes = {
        AccountController.class,
        AdminAccountController.class,
        AccountControllersWebMvcTest.FixedClockConfig.class,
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
class AccountControllersWebMvcTest {

    private static final String TEST_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T05:30:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AccountService accountService;

    @Test
    void listAndGetAccountsRequireAuthAndReturnOwnerWallets() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account aliceWallet = buildAccount(accountId, aliceId, "PFW-P-ALICE00000000001", AccountStatus.ACTIVE, 0L);

        mockMvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        when(accountService.listAccountsForUser(aliceId)).thenReturn(List.of(aliceWallet));
        when(accountService.getAccountForCaller(accountId, aliceId, Set.of(RoleName.ROLE_USER)))
                .thenReturn(aliceWallet);

        mockMvc.perform(get("/api/v1/accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(accountId.toString()))
                .andExpect(jsonPath("$[0].ownerUserId").value(aliceId.toString()))
                .andExpect(jsonPath("$[0].balance").value(0.0))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(accountId.toString()))
                .andExpect(jsonPath("$.accountNumber").value("PFW-P-ALICE00000000001"));

        mockMvc.perform(get("/api/v1/accounts/not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));
    }

    @Test
    void getAccountPropagatesForbiddenAndNotFoundProblemDetails() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobAccountId = UUID.randomUUID();
        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));

        when(accountService.getAccountForCaller(bobAccountId, aliceId, Set.of(RoleName.ROLE_USER)))
                .thenThrow(new ForbiddenOperationException(
                        "ACCOUNT_ACCESS_DENIED", "You do not have permission to access this account."));

        mockMvc.perform(get("/api/v1/accounts/" + bobAccountId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        UUID missingId = UUID.randomUUID();
        when(accountService.getAccountForCaller(missingId, aliceId, Set.of(RoleName.ROLE_USER)))
                .thenThrow(new ResourceNotFoundException("ACCOUNT_NOT_FOUND", "Account was not found."));

        mockMvc.perform(get("/api/v1/accounts/" + missingId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_FOUND"));
    }

    @Test
    void adminStatusUpdateEnforcesAdminOnlyRbac() throws Exception {
        UUID accountId = UUID.randomUUID();
        String url = "/api/v1/admin/accounts/" + accountId + "/status";
        String body = objectMapper.writeValueAsString(Map.of("status", "FROZEN"));

        mockMvc.perform(patch(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        for (RoleName role : Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT, RoleName.ROLE_AUDITOR)) {
            mockMvc.perform(patch(url)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(UUID.randomUUID(), Set.of(role)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        verifyNoInteractions(accountService);
    }

    @Test
    void adminStatusUpdateValidatesPayloadAndTranslatesDomainErrors() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String url = "/api/v1/admin/accounts/" + accountId + "/status";

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("status")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "status", "FROZEN",
                                "reason", "x".repeat(UpdateAccountStatusRequest.MAX_REASON_LENGTH + 1)
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("reason")));

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SUSPENDED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));

        Account frozen = buildAccount(accountId, UUID.randomUUID(), "PFW-P-0000000000000001", AccountStatus.FROZEN, 1L);
        when(accountService.updateAccountStatus(accountId, adminId, AccountStatus.FROZEN, "Velocity alert"))
                .thenReturn(frozen);

        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "status", "FROZEN",
                                "reason", "Velocity alert"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"))
                .andExpect(jsonPath("$.version").value(1));

        verify(accountService).updateAccountStatus(accountId, adminId, AccountStatus.FROZEN, "Velocity alert");

        when(accountService.updateAccountStatus(accountId, adminId, AccountStatus.ACTIVE, null))
                .thenThrow(new InvalidStateTransitionException("ACCOUNT_CLOSED", "Account Closed", "Cannot reopen."));
        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "ACTIVE"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_CLOSED"));

        when(accountService.updateAccountStatus(accountId, adminId, AccountStatus.CLOSED, null))
                .thenThrow(new BusinessRuleException(
                        "SYSTEM_ACCOUNT_IMMUTABLE_STATUS", "Immutable", "System accounts cannot be closed."));
        mockMvc.perform(patch(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "CLOSED"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("SYSTEM_ACCOUNT_IMMUTABLE_STATUS"));

        UUID fundedAccountId = UUID.randomUUID();
        when(accountService.updateAccountStatus(fundedAccountId, adminId, AccountStatus.CLOSED, null))
                .thenThrow(new BusinessRuleException(
                        "ACCOUNT_NON_ZERO_BALANCE",
                        "Account Has Non-Zero Balance",
                        "Cannot close an account with a non-zero balance."));
        mockMvc.perform(patch("/api/v1/admin/accounts/" + fundedAccountId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "CLOSED"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NON_ZERO_BALANCE"));
    }

    @Test
    void updateRequestToStringOmitsFreeTextReason() {
        UpdateAccountStatusRequest request =
                new UpdateAccountStatusRequest(AccountStatus.FROZEN, "Sensitive fraud note");
        assertThat(request.toString()).doesNotContain("Sensitive fraud note");
    }

    private static Account buildAccount(
            UUID accountId,
            UUID ownerId,
            String accountNumber,
            AccountStatus status,
            long version
    ) {
        Account account = Account.createPersonal(accountNumber, ownerId, "INR");
        ReflectionTestUtils.setField(account, "id", accountId);
        ReflectionTestUtils.setField(account, "status", status);
        ReflectionTestUtils.setField(account, "version", version);
        return account;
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

package com.payflow.ledger.api;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.config.SecurityConfig;
import com.payflow.account.security.JwtTokenVerifier;
import com.payflow.account.security.ProblemDetailAccessDeniedHandler;
import com.payflow.account.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.account.security.RoleName;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.common.web.PagedResponse;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.service.LedgerQueryService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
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

@WebMvcTest(controllers = LedgerController.class)
@ContextConfiguration(classes = {
        LedgerController.class,
        LedgerControllerWebMvcTest.FixedClockConfig.class,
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
class LedgerControllerWebMvcTest {

    private static final String TEST_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T08:45:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LedgerQueryService ledgerQueryService;

    @Test
    void ledgerEndpointRequiresAuthAndReturnsPagedResponseWithFilters() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Instant from = Instant.parse("2027-01-01T00:00:00Z");
        Instant to = Instant.parse("2027-01-02T23:59:59Z");

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        LedgerStatementEntryResponse entry = new LedgerStatementEntryResponse(
                entryId, journalId, "P2P-001", JournalTxType.P2P_TRANSFER, "INR",
                LedgerDirection.DEBIT, new BigDecimal("102.0000"), new BigDecimal("398.0000"),
                "Alice to Bob", FIXED_NOW);
        PagedResponse<LedgerStatementEntryResponse> page =
                new PagedResponse<>(List.of(entry), 1, 25, 26, 2, false, true, false, true);

        when(ledgerQueryService.getAccountStatement(
                accountId, ownerId, Set.of(RoleName.ROLE_USER), from, to, LedgerDirection.DEBIT, 1, 25))
                .thenReturn(page);

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + mintToken(ownerId, Set.of(RoleName.ROLE_USER)))
                        .param("from", from.toString())
                        .param("to", to.toString())
                        .param("direction", "DEBIT")
                        .param("page", "1")
                        .param("size", "25"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(entryId.toString()))
                .andExpect(jsonPath("$.content[0].journalId").value(journalId.toString()))
                .andExpect(jsonPath("$.content[0].referenceCode").value("P2P-001"))
                .andExpect(jsonPath("$.content[0].txType").value("P2P_TRANSFER"))
                .andExpect(jsonPath("$.content[0].currency").value("INR"))
                .andExpect(jsonPath("$.content[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.content[0].amount").value(102.0))
                .andExpect(jsonPath("$.content[0].balanceAfter").value(398.0))
                .andExpect(jsonPath("$.content[0].description").value("Alice to Bob"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(25))
                .andExpect(jsonPath("$.totalElements").value(26))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.first").value(false))
                .andExpect(jsonPath("$.last").value(true))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.hasPrevious").value(true));

        verify(ledgerQueryService).getAccountStatement(
                accountId, ownerId, Set.of(RoleName.ROLE_USER), from, to, LedgerDirection.DEBIT, 1, 25);
    }

    @Test
    void validatesPaginationAndQueryParameterTypesWith400() throws Exception {
        UUID accountId = UUID.randomUUID();
        String token = mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("direction", "SIDEWAYS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("from", "not-a-timestamp"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));

        mockMvc.perform(get("/api/v1/accounts/not-a-uuid/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_PARAMETER"));

        verifyNoInteractions(ledgerQueryService);
    }

    @Test
    void translatesForbiddenNotFoundAndDateRangeErrors() throws Exception {
        UUID accountId = UUID.randomUUID();
        UUID callerId = UUID.randomUUID();
        String token = mintToken(callerId, Set.of(RoleName.ROLE_USER));

        when(ledgerQueryService.getAccountStatement(
                accountId, callerId, Set.of(RoleName.ROLE_USER), null, null, null, 0, 20))
                .thenThrow(new ForbiddenOperationException("ACCOUNT_ACCESS_DENIED", "Forbidden"))
                .thenThrow(new ResourceNotFoundException("ACCOUNT_NOT_FOUND", "Not found"))
                .thenThrow(new BusinessRuleException("INVALID_DATE_RANGE", "Invalid Date Range", "from > to"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/accounts/" + accountId + "/ledger")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));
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

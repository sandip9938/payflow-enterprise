package com.payflow.ledger.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.config.InternalWebMvcConfig;
import com.payflow.account.config.SecurityConfig;
import com.payflow.account.security.JwtTokenVerifier;
import com.payflow.account.security.ProblemDetailAccessDeniedHandler;
import com.payflow.account.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.account.service.InternalSecurityProperties;
import com.payflow.account.service.InternalServiceTokenVerifier;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.ledger.domain.JournalTransaction;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.domain.LedgerEntry;
import com.payflow.ledger.service.LedgerPostingCommand;
import com.payflow.ledger.service.LedgerPostingResult;
import com.payflow.ledger.service.LedgerService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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

@WebMvcTest(InternalLedgerController.class)
@ContextConfiguration(classes = {
        InternalLedgerController.class,
        InternalWebMvcConfig.class,
        SecurityConfig.class,
        JwtTokenVerifier.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class,
        InternalLedgerControllerWebMvcTest.TestConfig.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise"
})
class InternalLedgerControllerWebMvcTest {

    private static final String TEST_TOKEN = "payflow-unit-internal-token";
    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T10:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LedgerService ledgerService;

    @Test
    void enforcesInternalTokenAndPostsBalancedJournal() throws Exception {
        UUID clearingId = UUID.randomUUID();
        UUID userWalletId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        String body = """
                {
                  "referenceCode": "PAY-DEP-001",
                  "txType": "DEPOSIT",
                  "currency": "INR",
                  "description": "Top up",
                  "legs": [
                    {"accountId": "%s", "direction": "DEBIT", "amount": 100.00},
                    {"accountId": "%s", "direction": "CREDIT", "amount": 100.00}
                  ]
                }
                """.formatted(clearingId, userWalletId);

        mockMvc.perform(post("/internal/v1/ledger/postings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));
        verifyNoInteractions(ledgerService);

        JournalTransaction journal = new JournalTransaction(
                "PAY-DEP-001", JournalTxType.DEPOSIT, "INR", "Top up", null, null, FIXED_NOW);
        ReflectionTestUtils.setField(journal, "id", journalId);
        LedgerEntry debit = new LedgerEntry(
                journalId, clearingId, LedgerDirection.DEBIT,
                new BigDecimal("100.0000"), new BigDecimal("-100.0000"), FIXED_NOW);
        LedgerEntry credit = new LedgerEntry(
                journalId, userWalletId, LedgerDirection.CREDIT,
                new BigDecimal("100.0000"), new BigDecimal("100.0000"), FIXED_NOW.plusNanos(1000));
        when(ledgerService.post(any(LedgerPostingCommand.class)))
                .thenReturn(new LedgerPostingResult(journal, List.of(debit, credit)));

        mockMvc.perform(post("/internal/v1/ledger/postings")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.journalId").value(journalId.toString()))
                .andExpect(jsonPath("$.referenceCode").value("PAY-DEP-001"))
                .andExpect(jsonPath("$.entries[1].balanceAfter").value(100.0));
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        InternalServiceTokenVerifier internalServiceTokenVerifier() {
            return new InternalServiceTokenVerifier(new InternalSecurityProperties(TEST_TOKEN));
        }

        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}

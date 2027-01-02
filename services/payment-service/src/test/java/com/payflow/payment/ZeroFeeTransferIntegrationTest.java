package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.payment.integration.KycLimitsClient;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "payflow.fees.p2p-percent=0.00",
        "payflow.fees.p2p-flat-fee=0.00"
})
class ZeroFeeTransferIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WalletLedgerClient walletLedgerClient;

    @MockitoBean
    private KycLimitsClient kycLimitsClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void zeroFeeTransferPostsTwoLegJournalAndPersistsZeroFee() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletLedgerClient.getAccount(aliceWallet))
                .thenReturn(new AccountSnapshot(
                        aliceWallet, "PFW-A", aliceId, null, "PERSONAL", "INR",
                        new BigDecimal("500.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getAccount(bobWallet))
                .thenReturn(new AccountSnapshot(
                        bobWallet, "PFW-B", bobId, null, "PERSONAL", "INR",
                        new BigDecimal("25.0000"), "ACTIVE", 0L, now));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_1", "VERIFIED",
                        new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenReturn(new JournalPostingResponse(
                        journalId, "PAY-TRF-ZERO", "P2P_TRANSFER", "INR", now,
                        List.of(
                                new JournalPostingResponse.Entry(UUID.randomUUID(), aliceWallet, "DEBIT",
                                        new BigDecimal("150.0000"), new BigDecimal("350.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), bobWallet, "CREDIT",
                                        new BigDecimal("150.0000"), new BigDecimal("175.0000"), now)
                        )));

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-zero-it-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                                + bobWallet + "\",\"amount\":150.00,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentType").value("P2P_TRANSFER"))
                .andExpect(jsonPath("$.amount").value(150.0))
                .andExpect(jsonPath("$.feeAmount").value(0.0))
                .andExpect(jsonPath("$.totalDebited").value(150.0))
                .andExpect(jsonPath("$.newSourceBalance").value(350.0))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient, times(1)).postJournal(captor.capture());
        assertThat(captor.getValue().legs()).hasSize(2);
        assertThat(captor.getValue().legs().get(0))
                .isEqualTo(new JournalPostingPayload.Leg(aliceWallet, "DEBIT", new BigDecimal("150.0000")));
        assertThat(captor.getValue().legs().get(1))
                .isEqualTo(new JournalPostingPayload.Leg(bobWallet, "CREDIT", new BigDecimal("150.0000")));
        verify(walletLedgerClient, never()).getSystemAccount(any(), any());

        BigDecimal storedFee = jdbcTemplate.queryForObject(
                "SELECT fee_amount FROM payments", BigDecimal.class);
        assertThat(storedFee).isEqualByComparingTo("0.0000");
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

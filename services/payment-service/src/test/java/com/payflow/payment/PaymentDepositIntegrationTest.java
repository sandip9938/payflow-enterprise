package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.common.exception.PayFlowException;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class PaymentDepositIntegrationTest extends AbstractIntegrationTest {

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
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void happyPathDepositAndIdempotentReplayPostLedgerExactlyOnce() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID clearingId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletLedgerClient.getAccount(walletId))
                .thenReturn(account(walletId, aliceId, "INR", "ACTIVE"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_CLEARING", "INR"))
                .thenReturn(account(clearingId, null, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_0", "UNVERIFIED",
                        new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenReturn(new JournalPostingResponse(
                        journalId, "PAY-DEP-TEST", "DEPOSIT", "INR", now,
                        List.of(
                                new JournalPostingResponse.Entry(UUID.randomUUID(), clearingId, "DEBIT",
                                        new BigDecimal("500.0000"), new BigDecimal("-500.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), walletId, "CREDIT",
                                        new BigDecimal("500.0000"), new BigDecimal("500.0000"), now)
                        )));

        String token = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String body = """
                {"accountId":"%s","amount":500.00,"currency":"INR","description":"Top up"}
                """.formatted(walletId);

        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-replay-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentType").value("DEPOSIT"))
                .andExpect(jsonPath("$.sourceAccountId").value(clearingId.toString()))
                .andExpect(jsonPath("$.destinationAccountId").value(walletId.toString()))
                .andExpect(jsonPath("$.journalId").value(journalId.toString()))
                .andExpect(jsonPath("$.amount").value(500.0))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.newBalance").value(500.0));

        // Verify exact 2-leg journal payload sent to wallet-ledger-service
        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient, times(1)).postJournal(captor.capture());
        JournalPostingPayload posted = captor.getValue();
        assertThat(posted.txType()).isEqualTo("DEPOSIT");
        assertThat(posted.legs()).hasSize(2);
        assertThat(posted.legs().get(0).accountId()).isEqualTo(clearingId);
        assertThat(posted.legs().get(0).direction()).isEqualTo("DEBIT");
        assertThat(posted.legs().get(1).accountId()).isEqualTo(walletId);
        assertThat(posted.legs().get(1).direction()).isEqualTo("CREDIT");

        // Retry with canonically equivalent payload (500 vs 500.00, reordered keys) replays cached 201
        String equivalentBody = """
                {"currency":"INR","description":"Top up","amount":500,"accountId":"%s"}
                """.formatted(walletId);
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-replay-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(equivalentBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.journalId").value(journalId.toString()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        verify(walletLedgerClient, times(1)).postJournal(any());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class)).isEqualTo(1);

        // Same key with different payload returns 409 IDEMPOTENCY_KEY_REUSED
        String differentBody = """
                {"accountId":"%s","amount":600.00,"currency":"INR","description":"Top up"}
                """.formatted(walletId);
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-replay-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(differentBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void rejectsFrozenWalletKycLimitBadScaleAndMissingKey() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        String token = mintToken(aliceId, Set.of(RoleName.ROLE_USER));

        // Missing Idempotency-Key -> 400
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + walletId + "\",\"amount\":100.00,\"currency\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_IDEMPOTENCY_KEY"));

        // Bad scale (10.123) -> 400
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-bad-scale-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + walletId + "\",\"amount\":10.123,\"currency\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Frozen wallet -> 422
        when(walletLedgerClient.getAccount(walletId))
                .thenReturn(account(walletId, aliceId, "INR", "FROZEN"));
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-frozen-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + walletId + "\",\"amount\":100.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"));

        // KYC limit exceeded -> 422
        when(walletLedgerClient.getAccount(walletId))
                .thenReturn(account(walletId, aliceId, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_0", "UNVERIFIED",
                        new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-kyc-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + walletId + "\",\"amount\":5000.01,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("KYC_LIMIT_EXCEEDED"));

        verify(walletLedgerClient, times(0)).postJournal(any());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class)).isZero();
    }

    @Test
    void replayingFailedDepositReturnsProblemJsonWithFullRfc7807Fields() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        String token = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String body = "{\"accountId\":\"" + walletId + "\",\"amount\":100.00,\"currency\":\"INR\"}";

        when(walletLedgerClient.getAccount(walletId))
                .thenReturn(account(walletId, aliceId, "INR", "FROZEN"));

        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-replay-fail-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"));

        // Replay hits cached failure in idempotency_keys and returns full RFC 7807 problem+json
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-replay-fail-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/account-not-active"))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/api/v1/payments/deposits"))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        verify(walletLedgerClient, times(1)).getAccount(walletId);
    }

    @Test
    void adminCanDepositToUserWalletButNotSystemAccountAndCrossUserIsDenied() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWalletId = UUID.randomUUID();
        UUID clearingId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Instant now = Instant.now();

        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String bobToken = mintToken(bobId, Set.of(RoleName.ROLE_USER));

        when(walletLedgerClient.getAccount(aliceWalletId))
                .thenReturn(account(aliceWalletId, aliceId, "INR", "ACTIVE"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_CLEARING", "INR"))
                .thenReturn(account(clearingId, null, "INR", "ACTIVE"));
        when(walletLedgerClient.getAccount(clearingId))
                .thenReturn(account(clearingId, null, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_0", "UNVERIFIED",
                        new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenReturn(new JournalPostingResponse(
                        journalId, "PAY-DEP-ADMIN", "DEPOSIT", "INR", now,
                        List.of(
                                new JournalPostingResponse.Entry(UUID.randomUUID(), clearingId, "DEBIT",
                                        new BigDecimal("200.0000"), new BigDecimal("-200.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), aliceWalletId, "CREDIT",
                                        new BigDecimal("200.0000"), new BigDecimal("200.0000"), now)
                        )));

        // Cross-user deposit by Bob into Alice's wallet -> 403 ACCOUNT_ACCESS_DENIED
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-cross-user-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + aliceWalletId + "\",\"amount\":200.00,\"currency\":\"INR\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        // Admin deposit into SYSTEM_CLEARING -> 422 SYSTEM_ACCOUNT_DEPOSIT_NOT_ALLOWED
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-sys-admin-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + clearingId + "\",\"amount\":200.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("SYSTEM_ACCOUNT_DEPOSIT_NOT_ALLOWED"));

        // Admin deposit into Alice's wallet -> 201 SUCCEEDED
        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-alice-admin-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + aliceWalletId + "\",\"amount\":200.00,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.journalId").value(journalId.toString()));

        verify(walletLedgerClient, times(1)).postJournal(any());
    }

    @Test
    void badGatewayDuringPostJournalLeavesPaymentProcessingAndKeyInProgress() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID clearingId = UUID.randomUUID();
        String token = mintToken(aliceId, Set.of(RoleName.ROLE_USER));

        when(walletLedgerClient.getAccount(walletId))
                .thenReturn(account(walletId, aliceId, "INR", "ACTIVE"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_CLEARING", "INR"))
                .thenReturn(account(clearingId, null, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_0", "UNVERIFIED",
                        new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenThrow(new PayFlowException(
                        HttpStatus.BAD_GATEWAY, "LEDGER_POST_FAILED", "Downstream Service Error", "Bad gateway") {
                });

        mockMvc.perform(post("/api/v1/payments/deposits")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "dep-502-it-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + walletId + "\",\"amount\":300.00,\"currency\":\"INR\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.errorCode").value("LEDGER_POST_FAILED"));

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM payments", String.class))
                .isEqualTo("PROCESSING");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM idempotency_keys WHERE idempotency_key = 'dep-502-it-001'", String.class))
                .isEqualTo("IN_PROGRESS");
    }

    private static AccountSnapshot account(UUID id, UUID ownerId, String currency, String status) {
        return new AccountSnapshot(
                id, "PFW-1", ownerId, null, ownerId == null ? "SYSTEM_CLEARING" : "PERSONAL",
                currency, BigDecimal.ZERO, status, 0L, Instant.now());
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

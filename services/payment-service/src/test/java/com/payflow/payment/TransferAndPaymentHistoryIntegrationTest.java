package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.KycLimitsClient;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.sql.Timestamp;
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
        "payflow.fees.p2p-percent=2.00",
        "payflow.fees.p2p-flat-fee=0.00"
})
class TransferAndPaymentHistoryIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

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
    void happyPathFeeSplitTransferAndIdempotentReplayPostThreeLegJournalOnce() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        UUID feeAccount = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletLedgerClient.getAccount(aliceWallet))
                .thenReturn(account(aliceWallet, aliceId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(bobWallet))
                .thenReturn(account(bobWallet, bobId, "PERSONAL", "INR", "ACTIVE", "10.0000"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_FEE_REVENUE", "INR"))
                .thenReturn(account(feeAccount, null, "SYSTEM_FEE_REVENUE", "INR", "ACTIVE", "0.0000"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_1", "VERIFIED",
                        new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenReturn(new JournalPostingResponse(
                        journalId, "PAY-TRF-IT", "P2P_TRANSFER", "INR", now,
                        List.of(
                                new JournalPostingResponse.Entry(UUID.randomUUID(), aliceWallet, "DEBIT",
                                        new BigDecimal("102.0000"), new BigDecimal("398.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), bobWallet, "CREDIT",
                                        new BigDecimal("100.0000"), new BigDecimal("110.0000"), now),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), feeAccount, "CREDIT",
                                        new BigDecimal("2.0000"), new BigDecimal("2.0000"), now)
                        )));

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String body = """
                {"sourceAccountId":"%s","destinationAccountId":"%s","amount":100.00,"currency":"INR","description":"Split bill"}
                """.formatted(aliceWallet, bobWallet);

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-it-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentType").value("P2P_TRANSFER"))
                .andExpect(jsonPath("$.amount").value(100.0))
                .andExpect(jsonPath("$.feeAmount").value(2.0))
                .andExpect(jsonPath("$.totalDebited").value(102.0))
                .andExpect(jsonPath("$.newSourceBalance").value(398.0))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient, times(1)).postJournal(captor.capture());
        assertThat(captor.getValue().legs()).hasSize(3);
        assertThat(captor.getValue().legs().get(0).amount()).isEqualByComparingTo("102.0000");
        assertThat(captor.getValue().legs().get(1).amount()).isEqualByComparingTo("100.0000");
        assertThat(captor.getValue().legs().get(2).accountId()).isEqualTo(feeAccount);
        assertThat(captor.getValue().legs().get(2).amount()).isEqualByComparingTo("2.0000");

        // Canonically equivalent retry replays cached 201
        String equivalentBody = """
                {"currency":"INR","description":"Split bill","amount":100,"destinationAccountId":"%s","sourceAccountId":"%s"}
                """.formatted(bobWallet, aliceWallet);
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-it-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(equivalentBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.journalId").value(journalId.toString()));

        verify(walletLedgerClient, times(1)).postJournal(any());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsSelfTransferInsufficientBalanceFrozenAccountsAndCurrencyMismatch() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));

        // Self-transfer -> 422
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-self-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                                + aliceWallet + "\",\"amount\":50.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("SELF_TRANSFER_NOT_ALLOWED"));

        // Frozen source -> 422
        when(walletLedgerClient.getAccount(aliceWallet))
                .thenReturn(account(aliceWallet, aliceId, "PERSONAL", "INR", "FROZEN", "500.0000"));
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-frz-src")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                                + bobWallet + "\",\"amount\":50.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"));

        // Frozen receiver -> 422
        when(walletLedgerClient.getAccount(aliceWallet))
                .thenReturn(account(aliceWallet, aliceId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(bobWallet))
                .thenReturn(account(bobWallet, bobId, "PERSONAL", "INR", "FROZEN", "0.0000"));
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-frz-dst")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                                + bobWallet + "\",\"amount\":50.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"));

        // Currency mismatch -> 422
        when(walletLedgerClient.getAccount(bobWallet))
                .thenReturn(account(bobWallet, bobId, "PERSONAL", "USD", "ACTIVE", "0.0000"));
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-curr-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                                + bobWallet + "\",\"amount\":50.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("CURRENCY_MISMATCH"));

        // Insufficient balance (100 + 2 fee > 101) -> 422
        when(walletLedgerClient.getAccount(aliceWallet))
                .thenReturn(account(aliceWallet, aliceId, "PERSONAL", "INR", "ACTIVE", "101.0000"));
        when(walletLedgerClient.getAccount(bobWallet))
                .thenReturn(account(bobWallet, bobId, "PERSONAL", "INR", "ACTIVE", "0.0000"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(new KycLimitsSnapshot(
                        aliceId, "TIER_1", "VERIFIED",
                        new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00")));
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-insuff-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                                + bobWallet + "\",\"amount\":100.00,\"currency\":\"INR\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INSUFFICIENT_FUNDS"));

        verify(walletLedgerClient, times(0)).postJournal(any());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class)).isZero();
    }

    @Test
    void paymentHistoryEnforcesParticipantAdminAuditorAccessAndPagination() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID carolId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();

        UUID clearingWallet = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();

        Payment aliceDeposit = saveSucceededPayment(
                "PAY-DEP-HIST-1", PaymentType.DEPOSIT, clearingWallet, aliceWallet,
                new BigDecimal("500.0000"), BigDecimal.ZERO, aliceId);
        Payment transfer1 = saveSucceededPayment(
                "PAY-TRF-HIST-1", PaymentType.P2P_TRANSFER, aliceWallet, bobWallet,
                new BigDecimal("100.0000"), new BigDecimal("2.0000"), aliceId);
        Payment transfer2 = saveSucceededPayment(
                "PAY-TRF-HIST-2", PaymentType.P2P_TRANSFER, bobWallet, aliceWallet,
                new BigDecimal("25.0000"), new BigDecimal("0.5000"), bobId);

        when(walletLedgerClient.getAccountsByOwner(aliceId))
                .thenReturn(List.of(account(aliceWallet, aliceId, "PERSONAL", "INR", "ACTIVE", "0.0000")));
        when(walletLedgerClient.getAccountsByOwner(bobId))
                .thenReturn(List.of(account(bobWallet, bobId, "PERSONAL", "INR", "ACTIVE", "0.0000")));
        when(walletLedgerClient.getAccountsByOwner(carolId)).thenReturn(List.of());

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String bobToken = mintToken(bobId, Set.of(RoleName.ROLE_USER));
        String carolToken = mintToken(carolId, Set.of(RoleName.ROLE_USER));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String auditorToken = mintToken(auditorId, Set.of(RoleName.ROLE_AUDITOR));

        // Alice sees all 3 (deposit + both transfers), paginated size=2 -> page 0 has 2, hasNext=true
        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));

        // Bob sees only the 2 P2P transfers (not Alice's deposit)
        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        // Bob denied access to Alice's private deposit
        mockMvc.perform(get("/api/v1/payments/" + aliceDeposit.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_ACCESS_DENIED"));

        // Bob CAN view transfer where he is recipient or sender
        mockMvc.perform(get("/api/v1/payments/" + transfer1.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(transfer1.getId().toString()));

        // Carol sees empty list and gets 403 on Alice's account filter / payment ID
        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + carolToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + carolToken)
                        .param("accountId", aliceWallet.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/payments/" + transfer2.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + carolToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_ACCESS_DENIED"));

        // Admin & Auditor see all payments and filter by paymentType
        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("paymentType", "P2P_TRANSFER")
                        .param("status", "SUCCEEDED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2));

        mockMvc.perform(get("/api/v1/payments/" + aliceDeposit.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalRef").value("PAY-DEP-HIST-1"));

        // Missing payment -> 404; invalid date range -> 422
        mockMvc.perform(get("/api/v1/payments/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_NOT_FOUND"));

        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("from", "2027-01-05T00:00:00Z")
                        .param("to", "2027-01-01T00:00:00Z"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));

        // size > 100 is capped at 100
        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("size", "250"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(3));

        // Invalid pagination params return 400 VALIDATION_FAILED (matching LedgerController)
        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Valid inclusive from/to timestamp filtering
        Instant t1 = Instant.parse("2027-01-01T10:00:00Z");
        Instant t2 = Instant.parse("2027-01-02T10:00:00Z");
        Instant t3 = Instant.parse("2027-01-03T10:00:00Z");
        jdbcTemplate.update("UPDATE payments SET created_at = ? WHERE id = ?", Timestamp.from(t1), aliceDeposit.getId());
        jdbcTemplate.update("UPDATE payments SET created_at = ? WHERE id = ?", Timestamp.from(t2), transfer1.getId());
        jdbcTemplate.update("UPDATE payments SET created_at = ? WHERE id = ?", Timestamp.from(t3), transfer2.getId());

        mockMvc.perform(get("/api/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("from", t2.toString())
                        .param("to", t3.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(transfer2.getId().toString()))
                .andExpect(jsonPath("$.content[1].id").value(transfer1.getId().toString()));
    }

    @Test
    void replayingFailedTransferReturnsCachedProblemJsonAndAdminIsForbidden() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String body = "{\"sourceAccountId\":\"" + aliceWallet + "\",\"destinationAccountId\":\""
                + bobWallet + "\",\"amount\":50.00,\"currency\":\"INR\"}";

        // ROLE_ADMIN is rejected with 403 FORBIDDEN_OPERATION
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-admin-deny-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // First failed attempt (frozen sender) returns 422 problem+json
        when(walletLedgerClient.getAccount(aliceWallet))
                .thenReturn(account(aliceWallet, aliceId, "PERSONAL", "INR", "FROZEN", "500.0000"));
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-replay-fail-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"));

        // Retry with same Idempotency-Key replays cached 422 RFC 7807 payload without hitting downstream again
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "trf-replay-fail-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/account-not-active"))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value("/api/v1/transfers"))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_ACTIVE"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        verify(walletLedgerClient, times(1)).getAccount(aliceWallet);
    }

    private Payment saveSucceededPayment(
            String ref, PaymentType type, UUID source, UUID dest,
            BigDecimal amount, BigDecimal fee, UUID initiatedBy) {
        Payment p = new Payment(ref, type, source, dest, null, null, amount, fee, "INR", initiatedBy, null);
        p.markPending();
        p.markProcessing();
        p.markSucceeded(UUID.randomUUID());
        return paymentRepository.saveAndFlush(p);
    }

    private static AccountSnapshot account(
            UUID id, UUID ownerId, String type, String currency, String status, String balance) {
        return new AccountSnapshot(
                id, "PFW-1", ownerId, null, type, currency, new BigDecimal(balance), status, 0L, Instant.now());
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

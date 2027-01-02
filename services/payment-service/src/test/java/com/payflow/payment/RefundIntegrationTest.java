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

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.payment.api.dto.RefundRequest;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.payment.service.RefundService;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
class RefundIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private RefundService refundService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WalletLedgerClient walletLedgerClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void fullRefundLinksOriginalJournalAndReplaysIdempotently() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID originalJournalId = UUID.randomUUID();
        UUID refundJournalId = UUID.randomUUID();

        Payment original = seedSucceededMerchantPayment(
                "PAY-MRC-FULL-REF", merchantId, merchantOwnerId, customerWalletId, merchantWalletId,
                originalJournalId, new BigDecimal("500.0000"), new BigDecimal("7.5000"));

        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, merchantOwnerId, merchantId));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenAnswer(inv -> {
                    JournalPostingPayload p = inv.getArgument(0);
                    return new JournalPostingResponse(
                            refundJournalId, p.referenceCode(), p.txType(), p.currency(), Instant.now(), List.of());
                });

        String merchantToken = mintToken(merchantOwnerId, Set.of(RoleName.ROLE_MERCHANT));
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-full-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500.00,\"reason\":\"Customer cancelled\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentType").value("REFUND"))
                .andExpect(jsonPath("$.originalPaymentId").value(original.getId().toString()))
                .andExpect(jsonPath("$.originalPaymentStatus").value("REFUNDED"))
                .andExpect(jsonPath("$.originalJournalId").value(originalJournalId.toString()))
                .andExpect(jsonPath("$.journalId").value(refundJournalId.toString()))
                .andExpect(jsonPath("$.totalRefunded").value(500.0))
                .andExpect(jsonPath("$.remainingRefundable").value(0.0));

        // Verify compensating journal reverses direction and links originalJournalId
        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient, times(1)).postJournal(captor.capture());
        assertThat(captor.getValue().txType()).isEqualTo("REFUND");
        assertThat(captor.getValue().originalJournalId()).isEqualTo(originalJournalId);
        assertThat(captor.getValue().legs()).containsExactly(
                new JournalPostingPayload.Leg(merchantWalletId, "DEBIT", new BigDecimal("500.0000")),
                new JournalPostingPayload.Leg(customerWalletId, "CREDIT", new BigDecimal("500.0000"))
        );

        // Idempotent replay returns cached 201 without posting twice
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-full-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500.00,\"reason\":\"Customer cancelled\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.journalId").value(refundJournalId.toString()));

        verify(walletLedgerClient, times(1)).postJournal(any());
        assertThat(paymentRepository.findById(original.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void sequentialPartialRefundsTransitionToRefundedAndOverRefundReturns422() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID originalJournalId = UUID.randomUUID();

        Payment original = seedSucceededMerchantPayment(
                "PAY-MRC-PART-REF", merchantId, merchantOwnerId, customerWalletId, merchantWalletId,
                originalJournalId, new BigDecimal("1000.0000"), new BigDecimal("15.0000"));

        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, merchantOwnerId, merchantId));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenAnswer(inv -> {
                    JournalPostingPayload p = inv.getArgument(0);
                    return new JournalPostingResponse(
                            UUID.randomUUID(), p.referenceCode(), p.txType(), p.currency(), Instant.now(), List.of());
                });

        String merchantToken = mintToken(merchantOwnerId, Set.of(RoleName.ROLE_MERCHANT));

        // Partial refund #1: 400.00 -> PARTIALLY_REFUNDED
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-part-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":400.00}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalPaymentStatus").value("PARTIALLY_REFUNDED"))
                .andExpect(jsonPath("$.totalRefunded").value(400.0))
                .andExpect(jsonPath("$.remainingRefundable").value(600.0));

        // Over-refund attempt: 600.01 -> 422 REFUND_AMOUNT_EXCEEDS_REMAINDER
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-over-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":600.01}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("REFUND_AMOUNT_EXCEEDS_REMAINDER"));

        // Partial refund #2: 600.00 -> REFUNDED (terminal)
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-part-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":600.00}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalPaymentStatus").value("REFUNDED"))
                .andExpect(jsonPath("$.totalRefunded").value(1000.0))
                .andExpect(jsonPath("$.remainingRefundable").value(0.0));

        // Additional refund after full refund -> 422 PAYMENT_NOT_REFUNDABLE
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-after-full")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":1.00}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_NOT_REFUNDABLE"));

        verify(walletLedgerClient, times(2)).postJournal(any());
        assertThat(paymentRepository.findById(original.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void enforcesAuthorizationForOtherMerchantsUsersAndAdminAndPreventsConcurrentOverRefund() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID otherMerchantOwnerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();

        Payment original = seedSucceededMerchantPayment(
                "PAY-MRC-AUTH-REF", merchantId, merchantOwnerId, customerWalletId, merchantWalletId,
                UUID.randomUUID(), new BigDecimal("1000.0000"), new BigDecimal("15.0000"));

        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, merchantOwnerId, merchantId));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenAnswer(inv -> {
                    JournalPostingPayload p = inv.getArgument(0);
                    return new JournalPostingResponse(
                            UUID.randomUUID(), p.referenceCode(), p.txType(), p.currency(), Instant.now(), List.of());
                });

        // Other merchant -> 403 REFUND_ACCESS_DENIED
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer "
                                + mintToken(otherMerchantOwnerId, Set.of(RoleName.ROLE_MERCHANT)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-other-mrc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("REFUND_ACCESS_DENIED"));

        // ROLE_USER -> 403 FORBIDDEN_OPERATION
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer "
                                + mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER)))
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // Concurrent 600 + 600 refunds by Admin on 1000 payment -> exactly 1 succeeds, 1 fails 422
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> f1 = executor.submit(() -> runConcurrentRefund(
                    original.getId(), adminId, "ref-conc-1", ready, start, succeeded, rejected));
            Future<?> f2 = executor.submit(() -> runConcurrentRefund(
                    original.getId(), adminId, "ref-conc-2", ready, start, succeeded, rejected));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            f1.get(15, TimeUnit.SECONDS);
            f2.get(15, TimeUnit.SECONDS);
        }

        assertThat(succeeded.get()).isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(1);
        assertThat(paymentRepository.findById(original.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);
        verify(walletLedgerClient, times(1)).postJournal(any());
    }

    @Test
    void ambiguous5xxRetainsReservationAndEdgeCasesReturnExpectedStatusesAndCached422() throws Exception {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String merchantToken = mintToken(merchantOwnerId, Set.of(RoleName.ROLE_MERCHANT));

        // 1. Missing payment -> 404 PAYMENT_NOT_FOUND
        mockMvc.perform(post("/api/v1/payments/" + UUID.randomUUID() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-missing-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_NOT_FOUND"));

        // 2. ROLE_MERCHANT refunding non-merchant P2P_TRANSFER -> 403 REFUND_ACCESS_DENIED
        Payment p2p = new Payment(
                "PAY-P2P-NO-MRC", PaymentType.P2P_TRANSFER, customerWalletId, merchantWalletId,
                null, null, new BigDecimal("200.0000"), BigDecimal.ZERO, "INR", customerWalletId, null);
        p2p.markPending();
        p2p.markProcessing();
        p2p.markSucceeded(UUID.randomUUID());
        Payment savedP2p = paymentRepository.saveAndFlush(p2p);

        mockMvc.perform(post("/api/v1/payments/" + savedP2p.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-p2p-deny")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("REFUND_ACCESS_DENIED"));

        // 3. Refunding a REFUND payment -> 422 PAYMENT_NOT_REFUNDABLE
        Payment refundRow = new Payment(
                "PAY-REF-ROW", PaymentType.REFUND, merchantWalletId, customerWalletId,
                merchantId, savedP2p.getId(), new BigDecimal("50.0000"), BigDecimal.ZERO, "INR", adminId, null);
        refundRow.markPending();
        refundRow.markProcessing();
        refundRow.markSucceeded(UUID.randomUUID());
        Payment savedRefundRow = paymentRepository.saveAndFlush(refundRow);

        mockMvc.perform(post("/api/v1/payments/" + savedRefundRow.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-of-ref")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_NOT_REFUNDABLE"));

        // 4. Ambiguous 5xx during postJournal retains PROCESSING reservation
        Payment original = seedSucceededMerchantPayment(
                "PAY-MRC-502-RES", merchantId, merchantOwnerId, customerWalletId, merchantWalletId,
                UUID.randomUUID(), new BigDecimal("1000.0000"), new BigDecimal("15.0000"));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenThrow(new PayFlowException(HttpStatus.BAD_GATEWAY, "LEDGER_AMBIGUOUS", "Downstream Error", "502") {
                });

        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-502-ambig")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":700.00}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.errorCode").value("LEDGER_AMBIGUOUS"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM payments WHERE original_payment_id = ?", String.class, original.getId()))
                .isEqualTo("PROCESSING");

        // Subsequent 400 refund exceeds remaining 300.00 -> 422 REFUND_AMOUNT_EXCEEDS_REMAINDER
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-over-after-502")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":400.00}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("REFUND_AMOUNT_EXCEEDS_REMAINDER"));

        // 5. Retry over-refund with same Idempotency-Key replays cached 422 problem+json
        mockMvc.perform(post("/api/v1/payments/" + original.getId() + "/refunds")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "ref-over-after-502")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":400.00}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/refund-amount-exceeds-remainder"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.instance").value("/api/v1/payments/" + original.getId() + "/refunds"))
                .andExpect(jsonPath("$.errorCode").value("REFUND_AMOUNT_EXCEEDS_REMAINDER"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());

        verify(walletLedgerClient, times(1)).postJournal(any());
    }

    private void runConcurrentRefund(
            UUID originalId, UUID adminId, String key,
            CountDownLatch ready, CountDownLatch start,
            AtomicInteger succeeded, AtomicInteger rejected) {
        ready.countDown();
        try {
            assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
            refundService.refund(originalId, adminId, Set.of(RoleName.ROLE_ADMIN), key,
                    new RefundRequest(new BigDecimal("600.00"), "Concurrent"));
            succeeded.incrementAndGet();
        } catch (BusinessRuleException ex) {
            assertThat(ex.getErrorCode()).isEqualTo("REFUND_AMOUNT_EXCEEDS_REMAINDER");
            rejected.incrementAndGet();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private Payment seedSucceededMerchantPayment(
            String ref, UUID merchantId, UUID merchantOwnerId,
            UUID customerWalletId, UUID merchantWalletId, UUID journalId,
            BigDecimal amount, BigDecimal fee) {
        Payment p = new Payment(
                ref, PaymentType.MERCHANT_PAYMENT, customerWalletId, merchantWalletId,
                merchantId, null, amount, fee, "INR", merchantOwnerId, null);
        p.markPending();
        p.markProcessing();
        p.markSucceeded(journalId);
        return paymentRepository.saveAndFlush(p);
    }

    private static AccountSnapshot account(UUID id, UUID ownerId, UUID merchantId) {
        return new AccountSnapshot(
                id, "PFW-M", ownerId, merchantId, "MERCHANT", "INR", BigDecimal.ZERO, "ACTIVE", 0L, Instant.now());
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

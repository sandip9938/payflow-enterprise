package com.payflow.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.payment.api.dto.DepositRequest;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.integration.KycLimitsClient;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.security.RoleName;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-02T10:30:00Z");

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private WalletLedgerClient walletLedgerClient;

    @Mock
    private KycLimitsClient kycLimitsClient;

    private ObjectMapper objectMapper;
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        paymentService = new PaymentService(
                paymentRepository,
                idempotencyService,
                walletLedgerClient,
                kycLimitsClient,
                objectMapper,
                new NoOpTransactionManager()
        );
    }

    @Test
    void depositReplaysCachedResponseWithoutCallingDownstreamServices() {
        UUID userId = UUID.randomUUID();
        DepositRequest request = new DepositRequest(UUID.randomUUID(), new BigDecimal("100.00"), "INR", null);
        when(idempotencyService.validateKey("deposit-key-1")).thenReturn("deposit-key-1");
        when(idempotencyService.acquire(eq(userId), eq("deposit-key-1"), eq(PaymentService.DEPOSIT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Replay(201, "{\"status\":\"SUCCEEDED\"}"));

        PaymentHttpResult result = paymentService.deposit(userId, Set.of(RoleName.ROLE_USER), "deposit-key-1", request);

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body()).isEqualTo("{\"status\":\"SUCCEEDED\"}");
        verifyNoInteractions(walletLedgerClient, kycLimitsClient, paymentRepository);
    }

    @Test
    void depositRejectsExcessDecimalScaleFrozenWalletCurrencyMismatchCrossUserAndKycLimit() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        when(idempotencyService.validateKey("deposit-key-2")).thenReturn("deposit-key-2");

        // Excess scale (10.123)
        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-key-2",
                new DepositRequest(walletId, new BigDecimal("10.123"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INVALID_AMOUNT_SCALE");

        when(idempotencyService.acquire(eq(aliceId), eq("deposit-key-2"), eq(PaymentService.DEPOSIT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "a".repeat(64)));

        // Cross-user deposit denied
        when(walletLedgerClient.getAccount(walletId)).thenReturn(account(walletId, bobId, "INR", "ACTIVE"));
        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-key-2",
                new DepositRequest(walletId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(ForbiddenOperationException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_ACCESS_DENIED");

        // Frozen wallet rejected
        when(walletLedgerClient.getAccount(walletId)).thenReturn(account(walletId, aliceId, "INR", "FROZEN"));
        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-key-2",
                new DepositRequest(walletId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        // Currency mismatch
        when(walletLedgerClient.getAccount(walletId)).thenReturn(account(walletId, aliceId, "USD", "ACTIVE"));
        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-key-2",
                new DepositRequest(walletId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("CURRENCY_MISMATCH");

        // KYC limit exceeded
        when(walletLedgerClient.getAccount(walletId)).thenReturn(account(walletId, aliceId, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(new KycLimitsSnapshot(
                aliceId, "TIER_0", "UNVERIFIED",
                new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-key-2",
                new DepositRequest(walletId, new BigDecimal("5000.01"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_LIMIT_EXCEEDED");

        // All 4 downstream/business rejections cached full RFC 7807 ProblemDetail payloads
        ArgumentCaptor<Integer> statusCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(idempotencyService, org.mockito.Mockito.times(4))
                .markFailed(eq(recordId), statusCaptor.capture(), bodyCaptor.capture());

        assertThat(statusCaptor.getAllValues()).containsExactly(403, 422, 422, 422);
        List<String> expectedCodes = List.of(
                "ACCOUNT_ACCESS_DENIED", "ACCOUNT_NOT_ACTIVE", "CURRENCY_MISMATCH", "KYC_LIMIT_EXCEEDED");
        for (int i = 0; i < expectedCodes.size(); i++) {
            JsonNode problem = objectMapper.readTree(bodyCaptor.getAllValues().get(i));
            assertThat(problem.get("type").asText()).startsWith("https://api.payflow.dev/errors/");
            assertThat(problem.get("title").asText()).isNotBlank();
            assertThat(problem.get("status").asInt()).isEqualTo(statusCaptor.getAllValues().get(i));
            assertThat(problem.get("detail").asText()).isNotBlank();
            assertThat(problem.get("instance").asText()).isEqualTo("/api/v1/payments/deposits");
            assertThat(problem.get("errorCode").asText()).isEqualTo(expectedCodes.get(i));
            assertThat(problem.get("correlationId").asText()).isNotBlank();
            assertThat(problem.get("timestamp").asText()).isNotBlank();
        }
    }

    @Test
    void depositRejectsSystemAccountTargetEvenForAdminAndCachesRfc7807Failure() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID clearingId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        when(idempotencyService.validateKey("deposit-sys-1")).thenReturn("deposit-sys-1");
        when(idempotencyService.acquire(eq(adminId), eq("deposit-sys-1"), eq(PaymentService.DEPOSIT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "b".repeat(64)));
        when(walletLedgerClient.getAccount(clearingId)).thenReturn(account(clearingId, null, "INR", "ACTIVE"));

        assertThatThrownBy(() -> paymentService.deposit(
                adminId, Set.of(RoleName.ROLE_ADMIN), "deposit-sys-1",
                new DepositRequest(clearingId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("SYSTEM_ACCOUNT_DEPOSIT_NOT_ALLOWED");

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(idempotencyService).markFailed(eq(recordId), eq(422), bodyCaptor.capture());
        JsonNode problem = objectMapper.readTree(bodyCaptor.getValue());
        assertThat(problem.get("errorCode").asText()).isEqualTo("SYSTEM_ACCOUNT_DEPOSIT_NOT_ALLOWED");
        assertThat(problem.get("status").asInt()).isEqualTo(422);
        assertThat(problem.get("instance").asText()).isEqualTo("/api/v1/payments/deposits");
        verifyNoInteractions(kycLimitsClient, paymentRepository);
    }

    @Test
    void depositLeavesPaymentProcessingAndKeyInProgressOnAmbiguousPosting5xx() {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID clearingId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        when(idempotencyService.validateKey("deposit-502-post")).thenReturn("deposit-502-post");
        when(idempotencyService.acquire(eq(aliceId), eq("deposit-502-post"), eq(PaymentService.DEPOSIT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "c".repeat(64)));
        when(walletLedgerClient.getAccount(walletId)).thenReturn(account(walletId, aliceId, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(new KycLimitsSnapshot(
                aliceId, "TIER_0", "UNVERIFIED",
                new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        when(walletLedgerClient.getSystemAccount("SYSTEM_CLEARING", "INR"))
                .thenReturn(account(clearingId, null, "INR", "ACTIVE"));

        Payment[] stored = new Payment[1];
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                ReflectionTestUtils.setField(p, "id", paymentId);
                ReflectionTestUtils.setField(p, "createdAt", NOW);
            }
            stored[0] = p;
            return p;
        });

        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class)))
                .thenThrow(new PayFlowException(
                        HttpStatus.BAD_GATEWAY, "LEDGER_UNAVAILABLE", "Downstream Service Error", "Bad gateway") {
                });

        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-502-post",
                new DepositRequest(walletId, new BigDecimal("250.00"), "INR", "Top up")))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "LEDGER_UNAVAILABLE");

        assertThat(stored[0].getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        verify(idempotencyService, never()).markFailed(any(), any(), any());
        verify(idempotencyService, never()).markCompleted(any(), anyInt(), any());
    }

    @Test
    void depositMarksKeyFailedWithoutCachingBodyOnPreCheck5xx() {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        when(idempotencyService.validateKey("deposit-502-pre")).thenReturn("deposit-502-pre");
        when(idempotencyService.acquire(eq(aliceId), eq("deposit-502-pre"), eq(PaymentService.DEPOSIT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "d".repeat(64)));
        when(walletLedgerClient.getAccount(walletId))
                .thenThrow(new PayFlowException(
                        HttpStatus.BAD_GATEWAY, "ACCOUNT_LOOKUP_FAILED", "Downstream Service Error", "Bad gateway") {
                });

        assertThatThrownBy(() -> paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-502-pre",
                new DepositRequest(walletId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "ACCOUNT_LOOKUP_FAILED");

        verify(idempotencyService).markFailed(recordId, null, null);
        verifyNoInteractions(paymentRepository, kycLimitsClient);
    }

    @Test
    void depositPostsTwoLegJournalAndMarksSucceededAndCompleted() {
        UUID aliceId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID clearingId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        when(idempotencyService.validateKey("deposit-happy-1")).thenReturn("deposit-happy-1");
        when(idempotencyService.acquire(eq(aliceId), eq("deposit-happy-1"), eq(PaymentService.DEPOSIT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "a".repeat(64)));
        when(walletLedgerClient.getAccount(walletId)).thenReturn(account(walletId, aliceId, "INR", "ACTIVE"));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(new KycLimitsSnapshot(
                aliceId, "TIER_0", "UNVERIFIED",
                new BigDecimal("1000.00"), new BigDecimal("2000.00"), new BigDecimal("5000.00")));
        when(walletLedgerClient.getSystemAccount("SYSTEM_CLEARING", "INR"))
                .thenReturn(account(clearingId, null, "INR", "ACTIVE"));

        Payment[] stored = new Payment[1];
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                ReflectionTestUtils.setField(p, "id", paymentId);
                ReflectionTestUtils.setField(p, "createdAt", NOW);
            }
            stored[0] = p;
            return p;
        });
        when(paymentRepository.findById(paymentId)).thenAnswer(inv -> Optional.ofNullable(stored[0]));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class))).thenReturn(
                new JournalPostingResponse(
                        journalId, "PAY-DEP-1", "DEPOSIT", "INR", NOW,
                        List.of(
                                new JournalPostingResponse.Entry(UUID.randomUUID(), clearingId, "DEBIT",
                                        new BigDecimal("2500.0000"), new BigDecimal("-2500.0000"), NOW),
                                new JournalPostingResponse.Entry(UUID.randomUUID(), walletId, "CREDIT",
                                        new BigDecimal("2500.0000"), new BigDecimal("2500.0000"), NOW)
                        )));

        PaymentHttpResult result = paymentService.deposit(
                aliceId, Set.of(RoleName.ROLE_USER), "deposit-happy-1",
                new DepositRequest(walletId, new BigDecimal("2500.00"), "INR", "Salary top-up"));

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body()).contains("\"status\":\"SUCCEEDED\"").contains("\"newBalance\":2500.0000");
        verify(idempotencyService).markCompleted(eq(recordId), eq(201), any());
    }

    private static AccountSnapshot account(UUID id, UUID ownerId, String currency, String status) {
        return new AccountSnapshot(
                id, "PFW-1", ownerId, null, ownerId == null ? "SYSTEM_CLEARING" : "PERSONAL",
                currency, BigDecimal.ZERO, status, 0L, NOW);
    }

    private static final class NoOpTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}

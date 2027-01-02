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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.outbox.service.OutboxService;
import com.payflow.payment.api.dto.TransferRequest;
import com.payflow.payment.config.FeeProperties;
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
import com.payflow.risk.service.RiskEvaluationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
class TransferServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-02T11:00:00Z");

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private WalletLedgerClient walletLedgerClient;

    @Mock
    private KycLimitsClient kycLimitsClient;

    @Mock
    private RiskEvaluationService riskEvaluationService;

    @Mock
    private OutboxService outboxService;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private TransferService serviceWithFee(BigDecimal percent, BigDecimal flat) {
        FeePolicyService feePolicy = new FeePolicyService(new FeeProperties(percent, flat, null));
        return new TransferService(
                paymentRepository, idempotencyService, feePolicy,
                walletLedgerClient, kycLimitsClient, riskEvaluationService, outboxService,
                objectMapper, new NoOpTransactionManager());
    }

    @Test
    void zeroFeeTransferPostsTwoLegBalancedJournal() {
        TransferService service = serviceWithFee(BigDecimal.ZERO, BigDecimal.ZERO);
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        UUID dstId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        when(idempotencyService.validateKey("trf-zero-1")).thenReturn("trf-zero-1");
        when(idempotencyService.acquire(eq(aliceId), eq("trf-zero-1"), eq(TransferService.TRANSFER_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "a".repeat(64)));
        when(walletLedgerClient.getAccount(srcId))
                .thenReturn(account(srcId, aliceId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, bobId, "PERSONAL", "INR", "ACTIVE", "0.0000"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(limits(aliceId, "1000.00"));
        stubPaymentPersistence(paymentId, true);
        when(walletLedgerClient.postJournal(any())).thenReturn(new JournalPostingResponse(
                journalId, "PAY-TRF-1", "P2P_TRANSFER", "INR", NOW,
                List.of(
                        new JournalPostingResponse.Entry(UUID.randomUUID(), srcId, "DEBIT",
                                new BigDecimal("100.0000"), new BigDecimal("400.0000"), NOW),
                        new JournalPostingResponse.Entry(UUID.randomUUID(), dstId, "CREDIT",
                                new BigDecimal("100.0000"), new BigDecimal("100.0000"), NOW)
                )));

        PaymentHttpResult result = service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-zero-1",
                new TransferRequest(srcId, dstId, new BigDecimal("100.00"), "INR", "Dinner"));

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body()).contains("\"feeAmount\":0.0000").contains("\"totalDebited\":100.0000");

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient).postJournal(captor.capture());
        assertThat(captor.getValue().legs()).hasSize(2);
        verify(walletLedgerClient, never()).getSystemAccount(any(), any());
        verify(idempotencyService).markCompleted(eq(recordId), eq(201), any());
    }

    @Test
    void positiveFeeTransferPostsThreeLegBalancedJournal() {
        TransferService service = serviceWithFee(new BigDecimal("2.00"), BigDecimal.ZERO);
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        UUID dstId = UUID.randomUUID();
        UUID feeId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        when(idempotencyService.validateKey("trf-fee-1")).thenReturn("trf-fee-1");
        when(idempotencyService.acquire(eq(aliceId), eq("trf-fee-1"), eq(TransferService.TRANSFER_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "b".repeat(64)));
        when(walletLedgerClient.getAccount(srcId))
                .thenReturn(account(srcId, aliceId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, bobId, "PERSONAL", "INR", "ACTIVE", "0.0000"));
        when(kycLimitsClient.getLimits(aliceId))
                .thenReturn(limits(aliceId, "1000.00"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_FEE_REVENUE", "INR"))
                .thenReturn(account(feeId, null, "SYSTEM_FEE_REVENUE", "INR", "ACTIVE", "0.0000"));
        stubPaymentPersistence(paymentId, true);
        when(walletLedgerClient.postJournal(any())).thenReturn(new JournalPostingResponse(
                journalId, "PAY-TRF-2", "P2P_TRANSFER", "INR", NOW,
                List.of(
                        new JournalPostingResponse.Entry(UUID.randomUUID(), srcId, "DEBIT",
                                new BigDecimal("102.0000"), new BigDecimal("398.0000"), NOW),
                        new JournalPostingResponse.Entry(UUID.randomUUID(), dstId, "CREDIT",
                                new BigDecimal("100.0000"), new BigDecimal("100.0000"), NOW),
                        new JournalPostingResponse.Entry(UUID.randomUUID(), feeId, "CREDIT",
                                new BigDecimal("2.0000"), new BigDecimal("2.0000"), NOW)
                )));

        PaymentHttpResult result = service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-fee-1",
                new TransferRequest(srcId, dstId, new BigDecimal("100.00"), "INR", "Rent"));

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body())
                .contains("\"feeAmount\":2.0000")
                .contains("\"totalDebited\":102.0000")
                .contains("\"newSourceBalance\":398.0000");

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient).postJournal(captor.capture());
        List<JournalPostingPayload.Leg> legs = captor.getValue().legs();
        assertThat(legs).hasSize(3);
        assertThat(legs.get(0)).isEqualTo(new JournalPostingPayload.Leg(srcId, "DEBIT", new BigDecimal("102.0000")));
        assertThat(legs.get(1)).isEqualTo(new JournalPostingPayload.Leg(dstId, "CREDIT", new BigDecimal("100.0000")));
        assertThat(legs.get(2)).isEqualTo(new JournalPostingPayload.Leg(feeId, "CREDIT", new BigDecimal("2.0000")));
    }

    @Test
    void rejectsSelfTransferSystemAccountsCrossUserFrozenMismatchKycAndInsufficientBalance() {
        TransferService service = serviceWithFee(new BigDecimal("2.00"), BigDecimal.ZERO);
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        UUID dstId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        when(idempotencyService.validateKey("trf-err-1")).thenReturn("trf-err-1");
        when(idempotencyService.acquire(eq(aliceId), eq("trf-err-1"), eq(TransferService.TRANSFER_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "c".repeat(64)));

        // Self-transfer -> 422
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, srcId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("SELF_TRANSFER_NOT_ALLOWED");

        // Cross-user source -> 403 (even if caller carries ROLE_ADMIN)
        when(walletLedgerClient.getAccount(srcId))
                .thenReturn(account(srcId, bobId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(ForbiddenOperationException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_ACCESS_DENIED");
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_ADMIN), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(ForbiddenOperationException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_ACCESS_DENIED");

        // System destination -> 422
        when(walletLedgerClient.getAccount(srcId))
                .thenReturn(account(srcId, aliceId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, null, "SYSTEM_CLEARING", "INR", "ACTIVE", "0.0000"));
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("SYSTEM_ACCOUNT_TRANSFER_NOT_ALLOWED");

        // Frozen receiver -> 422
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, bobId, "PERSONAL", "INR", "FROZEN", "0.0000"));
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        // Currency mismatch -> 422
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, bobId, "PERSONAL", "USD", "ACTIVE", "0.0000"));
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("CURRENCY_MISMATCH");

        // KYC limit exceeded -> 422
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, bobId, "PERSONAL", "INR", "ACTIVE", "0.0000"));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(limits(aliceId, "50.00"));
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("KYC_LIMIT_EXCEEDED");

        // Insufficient balance including 2% fee (100 + 2 = 102 > 101) -> 422
        when(walletLedgerClient.getAccount(srcId))
                .thenReturn(account(srcId, aliceId, "PERSONAL", "INR", "ACTIVE", "101.0000"));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(limits(aliceId, "1000.00"));
        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-err-1",
                new TransferRequest(srcId, dstId, new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INSUFFICIENT_FUNDS");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void marksKeyFailedWithoutCachingBodyOnPreCheck5xx() {
        TransferService service = serviceWithFee(BigDecimal.ZERO, BigDecimal.ZERO);
        UUID aliceId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        UUID dstId = UUID.randomUUID();
        UUID recordIdPre = UUID.randomUUID();

        when(idempotencyService.validateKey("trf-502-pre")).thenReturn("trf-502-pre");
        when(idempotencyService.acquire(eq(aliceId), eq("trf-502-pre"), eq(TransferService.TRANSFER_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordIdPre, "d".repeat(64)));
        when(walletLedgerClient.getAccount(srcId))
                .thenThrow(new PayFlowException(HttpStatus.BAD_GATEWAY, "LEDGER_DOWN", "Downstream Error", "502") {
                });

        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-502-pre",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "LEDGER_DOWN");
        verify(idempotencyService).markFailed(recordIdPre, null, null);
    }

    @Test
    void leavesPaymentProcessingAndKeyInProgressOnAmbiguousPosting5xx() {
        TransferService service = serviceWithFee(BigDecimal.ZERO, BigDecimal.ZERO);
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID srcId = UUID.randomUUID();
        UUID dstId = UUID.randomUUID();
        UUID recordIdPost = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        when(idempotencyService.validateKey("trf-502-post")).thenReturn("trf-502-post");
        when(idempotencyService.acquire(eq(aliceId), eq("trf-502-post"), eq(TransferService.TRANSFER_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordIdPost, "e".repeat(64)));
        when(walletLedgerClient.getAccount(srcId))
                .thenReturn(account(srcId, aliceId, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(dstId))
                .thenReturn(account(dstId, bobId, "PERSONAL", "INR", "ACTIVE", "0.0000"));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(limits(aliceId, "1000.00"));
        Payment[] stored = stubPaymentPersistence(paymentId, false);
        when(walletLedgerClient.postJournal(any()))
                .thenThrow(new PayFlowException(HttpStatus.BAD_GATEWAY, "POST_AMBIGUOUS", "Downstream Error", "502") {
                });

        assertThatThrownBy(() -> service.transfer(
                aliceId, Set.of(RoleName.ROLE_USER), "trf-502-post",
                new TransferRequest(srcId, dstId, new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "POST_AMBIGUOUS");

        assertThat(stored[0].getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        verify(idempotencyService, never()).markFailed(eq(recordIdPost), any(), any());
        verify(idempotencyService, never()).markCompleted(eq(recordIdPost), anyInt(), any());
    }

    private Payment[] stubPaymentPersistence(UUID paymentId, boolean stubFindById) {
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
        if (stubFindById) {
            when(paymentRepository.findById(paymentId)).thenAnswer(inv -> Optional.ofNullable(stored[0]));
        }
        return stored;
    }

    private static AccountSnapshot account(
            UUID id, UUID ownerId, String type, String currency, String status, String balance) {
        return new AccountSnapshot(
                id, "PFW-1", ownerId, null, type, currency, new BigDecimal(balance), status, 0L, NOW);
    }

    private static KycLimitsSnapshot limits(UUID userId, String maxSingleTx) {
        return new KycLimitsSnapshot(
                userId, "TIER_1", "VERIFIED",
                new BigDecimal(maxSingleTx), new BigDecimal("50000.00"), new BigDecimal("100000.00"));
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

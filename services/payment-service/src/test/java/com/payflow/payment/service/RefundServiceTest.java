package com.payflow.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.outbox.service.OutboxService;
import com.payflow.payment.api.dto.RefundRequest;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.security.RoleName;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class RefundServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-02T12:00:00Z");

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private WalletLedgerClient walletLedgerClient;

    @Mock
    private OutboxService outboxService;

    private RefundService refundService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        refundService = new RefundService(
                paymentRepository,
                idempotencyService,
                walletLedgerClient,
                outboxService,
                objectMapper,
                new NoOpTransactionManager()
        );
    }

    @Test
    void preCheck5xxMarksIdempotencyKeyFailedWithNullBodyAndCreatesNoRefundRow() {
        UUID originalId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        String endpoint = "POST /api/v1/payments/" + originalId + "/refunds";

        Payment original = succeededPayment(originalId, merchantId, merchantOwnerId, customerWalletId, merchantWalletId);

        when(idempotencyService.validateKey("ref-502-pre")).thenReturn("ref-502-pre");
        when(idempotencyService.acquire(eq(merchantOwnerId), eq("ref-502-pre"), eq(endpoint), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "a".repeat(64)));
        when(paymentRepository.findById(originalId)).thenReturn(Optional.of(original));
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenThrow(new PayFlowException(HttpStatus.BAD_GATEWAY, "LEDGER_DOWN", "Downstream Error", "502") {
                });

        assertThatThrownBy(() -> refundService.refund(
                originalId, merchantOwnerId, Set.of(RoleName.ROLE_MERCHANT), "ref-502-pre",
                new RefundRequest(new BigDecimal("100.00"), "Check")))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "LEDGER_DOWN");

        verify(idempotencyService).markFailed(recordId, null, null);
        verify(paymentRepository, org.mockito.Mockito.never()).saveAndFlush(any(Payment.class));
    }

    @Test
    void truncatesLongDownstreamFailureReasonTo500CharactersWithoutThrowingIllegalArgumentException() {
        UUID originalId = UUID.randomUUID();
        UUID refundId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        String endpoint = "POST /api/v1/payments/" + originalId + "/refunds";

        Payment original = succeededPayment(originalId, merchantId, merchantOwnerId, customerWalletId, merchantWalletId);

        when(idempotencyService.validateKey("ref-long-err")).thenReturn("ref-long-err");
        when(idempotencyService.acquire(eq(merchantOwnerId), eq("ref-long-err"), eq(endpoint), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "b".repeat(64)));
        when(paymentRepository.findById(originalId)).thenReturn(Optional.of(original));
        when(paymentRepository.findByIdForUpdate(originalId)).thenReturn(Optional.of(original));
        when(paymentRepository.sumReservedOrSucceededRefundAmount(originalId)).thenReturn(BigDecimal.ZERO);
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(new AccountSnapshot(merchantWalletId, "PFW-M", merchantOwnerId, merchantId,
                        "MERCHANT", "INR", BigDecimal.ZERO, "ACTIVE", 0L, NOW));

        Payment[] storedRefund = new Payment[1];
        when(paymentRepository.saveAndFlush(any(Payment.class))).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            if (p.getId() == null) {
                ReflectionTestUtils.setField(p, "id", refundId);
                ReflectionTestUtils.setField(p, "createdAt", NOW);
            }
            storedRefund[0] = p;
            return p;
        });
        when(paymentRepository.findById(refundId)).thenAnswer(inv -> Optional.ofNullable(storedRefund[0]));

        String longDetail = "x".repeat(650);
        when(walletLedgerClient.postJournal(any()))
                .thenThrow(new BusinessRuleException("DOWNSTREAM_RULE_ERROR", "Rule Violation", longDetail));

        assertThatThrownBy(() -> refundService.refund(
                originalId, merchantOwnerId, Set.of(RoleName.ROLE_MERCHANT), "ref-long-err",
                new RefundRequest(new BigDecimal("100.00"), "Long error")))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("DOWNSTREAM_RULE_ERROR");

        assertThat(storedRefund[0].getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(storedRefund[0].getFailureReason()).hasSize(Payment.MAX_FAILURE_REASON_LENGTH);
        assertThat(storedRefund[0].getFailureReason()).startsWith("DOWNSTREAM_RULE_ERROR: ");
        verify(idempotencyService).markFailed(eq(recordId), eq(422), any(String.class));
    }

    private static Payment succeededPayment(
            UUID id, UUID merchantId, UUID merchantOwnerId, UUID customerWalletId, UUID merchantWalletId) {
        Payment p = new Payment(
                "PAY-MRC-TEST", PaymentType.MERCHANT_PAYMENT, customerWalletId, merchantWalletId,
                merchantId, null, new BigDecimal("500.0000"), new BigDecimal("7.5000"), "INR", merchantOwnerId, null);
        ReflectionTestUtils.setField(p, "id", id);
        p.markPending();
        p.markProcessing();
        p.markSucceeded(UUID.randomUUID());
        return p;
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

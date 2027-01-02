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
import com.payflow.common.exception.PayFlowException;
import com.payflow.outbox.service.OutboxService;
import com.payflow.payment.api.dto.MerchantPaymentCommandRequest;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
class MerchantPaymentServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-02T12:00:00Z");

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private WalletLedgerClient walletLedgerClient;

    @Mock
    private OutboxService outboxService;

    private MerchantPaymentService service;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new MerchantPaymentService(
                paymentRepository,
                idempotencyService,
                walletLedgerClient,
                outboxService,
                objectMapper,
                new NoOpTransactionManager()
        );
    }

    @Test
    void calculatesBasisPointFeesWithHalfEvenRounding() {
        // 150 bps (1.50%) on 1000.00 -> 15.0000 fee, 985.0000 net
        BigDecimal fee150 = MerchantPaymentService.calculateBasisPointFee(new BigDecimal("1000.00"), 150);
        assertThat(fee150).isEqualByComparingTo("15.0000");
        assertThat(fee150.scale()).isEqualTo(4);
        assertThat(new BigDecimal("1000.0000").subtract(fee150)).isEqualByComparingTo("985.0000");

        // Zero fee
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("250.00"), 0))
                .isEqualByComparingTo("0.0000");

        // Banker's rounding (ROUND_HALF_EVEN) midpoint cases:
        // 1.00 * 50 / 10000 = 0.005 -> rounds to even 0.00
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("1.00"), 50))
                .isEqualByComparingTo("0.0000");
        // 3.00 * 50 / 10000 = 0.015 -> rounds to even 0.02
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("3.00"), 50))
                .isEqualByComparingTo("0.0200");
        // 5.00 * 50 / 10000 = 0.025 -> rounds to even 0.02
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("5.00"), 50))
                .isEqualByComparingTo("0.0200");
        // 100.00 * 275 / 10000 = 2.7500
        assertThat(MerchantPaymentService.calculateBasisPointFee(new BigDecimal("100.00"), 275))
                .isEqualByComparingTo("2.7500");
    }

    @Test
    void rejectsInvalidAmountOrFeeBps() {
        assertThatThrownBy(() -> MerchantPaymentService.calculateBasisPointFee(BigDecimal.ZERO, 150))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantPaymentService.calculateBasisPointFee(new BigDecimal("10.00"), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MerchantPaymentService.calculateBasisPointFee(new BigDecimal("10.00"), 10_001))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void zeroFeePostsTwoLegJournalWithoutSystemAccountLookup() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        when(idempotencyService.validateKey("mrc-zero-1")).thenReturn("mrc-zero-1");
        when(idempotencyService.acquire(eq(merchantId), eq("mrc-zero-1"),
                eq(MerchantPaymentService.MERCHANT_PAYMENT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "a".repeat(64)));
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenReturn(account(customerWalletId, UUID.randomUUID(), null, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, ownerId, merchantId, "MERCHANT", "INR", "ACTIVE", "0.0000"));
        stubPaymentPersistence(paymentId, true);
        when(walletLedgerClient.postJournal(any())).thenReturn(new JournalPostingResponse(
                journalId, "PAY-MRC-0", "MERCHANT_PAYMENT", "INR", NOW, List.of()));

        MerchantPaymentCommandRequest request = new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 0, customerWalletId,
                new BigDecimal("250.00"), "INR", "Zero fee checkout");

        PaymentHttpResult result = service.collect("mrc-zero-1", request);

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body())
                .contains("\"feeAmount\":0.0000")
                .contains("\"netMerchantAmount\":250.0000");

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient).postJournal(captor.capture());
        assertThat(captor.getValue().legs()).containsExactly(
                new JournalPostingPayload.Leg(customerWalletId, "DEBIT", new BigDecimal("250.0000")),
                new JournalPostingPayload.Leg(merchantWalletId, "CREDIT", new BigDecimal("250.0000"))
        );
        verify(walletLedgerClient, never()).getSystemAccount(any(), any());
        verify(idempotencyService).markCompleted(eq(recordId), eq(201), any());
    }

    @Test
    void fullFee10000BpsPostsTwoLegJournalSkippingZeroMerchantCreditLeg() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID feeAccountId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        when(idempotencyService.validateKey("mrc-full-fee-1")).thenReturn("mrc-full-fee-1");
        when(idempotencyService.acquire(eq(merchantId), eq("mrc-full-fee-1"),
                eq(MerchantPaymentService.MERCHANT_PAYMENT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "b".repeat(64)));
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenReturn(account(customerWalletId, UUID.randomUUID(), null, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, ownerId, merchantId, "MERCHANT", "INR", "ACTIVE", "0.0000"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_FEE_REVENUE", "INR"))
                .thenReturn(account(feeAccountId, null, null, "SYSTEM_FEE_REVENUE", "INR", "ACTIVE", "0.0000"));
        stubPaymentPersistence(paymentId, true);
        when(walletLedgerClient.postJournal(any())).thenReturn(new JournalPostingResponse(
                journalId, "PAY-MRC-FULL", "MERCHANT_PAYMENT", "INR", NOW, List.of()));

        MerchantPaymentCommandRequest request = new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 10_000, customerWalletId,
                new BigDecimal("100.00"), "INR", "100% fee test");

        PaymentHttpResult result = service.collect("mrc-full-fee-1", request);

        assertThat(result.status()).isEqualTo(201);
        assertThat(result.body())
                .contains("\"feeAmount\":100.0000")
                .contains("\"netMerchantAmount\":0.0000");

        ArgumentCaptor<JournalPostingPayload> captor = ArgumentCaptor.forClass(JournalPostingPayload.class);
        verify(walletLedgerClient).postJournal(captor.capture());
        assertThat(captor.getValue().legs()).containsExactly(
                new JournalPostingPayload.Leg(customerWalletId, "DEBIT", new BigDecimal("100.0000")),
                new JournalPostingPayload.Leg(feeAccountId, "CREDIT", new BigDecimal("100.0000"))
        );
        verify(idempotencyService).markCompleted(eq(recordId), eq(201), any());
    }

    @Test
    void rejectsSelfPaymentSystemCustomerFrozenWalletsAndCurrencyMismatchWithoutWritingPayment() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        when(idempotencyService.validateKey("mrc-err-1")).thenReturn("mrc-err-1");
        when(idempotencyService.acquire(eq(merchantId), eq("mrc-err-1"),
                eq(MerchantPaymentService.MERCHANT_PAYMENT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "c".repeat(64)));

        // Self-payment
        assertThatThrownBy(() -> service.collect("mrc-err-1", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, merchantWalletId,
                new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("SELF_TRANSFER_NOT_ALLOWED");

        // SYSTEM_* customer account
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenReturn(account(customerWalletId, null, null, "SYSTEM_CLEARING", "INR", "ACTIVE", "1000.0000"));
        assertThatThrownBy(() -> service.collect("mrc-err-1", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("SYSTEM_ACCOUNT_PAYMENT_NOT_ALLOWED");

        // Frozen customer wallet
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenReturn(account(customerWalletId, UUID.randomUUID(), null, "PERSONAL", "INR", "FROZEN", "1000.0000"));
        assertThatThrownBy(() -> service.collect("mrc-err-1", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        // Frozen merchant wallet
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenReturn(account(customerWalletId, UUID.randomUUID(), null, "PERSONAL", "INR", "ACTIVE", "1000.0000"));
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, ownerId, merchantId, "MERCHANT", "INR", "FROZEN", "0.0000"));
        assertThatThrownBy(() -> service.collect("mrc-err-1", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        // Currency mismatch
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, ownerId, merchantId, "MERCHANT", "USD", "ACTIVE", "0.0000"));
        assertThatThrownBy(() -> service.collect("mrc-err-1", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("CURRENCY_MISMATCH");

        verifyNoInteractions(paymentRepository);
    }

    @Test
    void marksKeyFailedWithoutBodyOnPreCheck5xx() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();

        when(idempotencyService.validateKey("mrc-502-pre")).thenReturn("mrc-502-pre");
        when(idempotencyService.acquire(eq(merchantId), eq("mrc-502-pre"),
                eq(MerchantPaymentService.MERCHANT_PAYMENT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "d".repeat(64)));
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenThrow(new PayFlowException(HttpStatus.BAD_GATEWAY, "LEDGER_DOWN", "Downstream Error", "502") {
                });

        assertThatThrownBy(() -> service.collect("mrc-502-pre", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("10.00"), "INR", null)))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "LEDGER_DOWN");

        verify(idempotencyService).markFailed(recordId, null, null);
        verifyNoInteractions(paymentRepository);
    }

    @Test
    void leavesPaymentProcessingAndKeyInProgressOnAmbiguousPosting5xx() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID feeAccountId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        when(idempotencyService.validateKey("mrc-502-post")).thenReturn("mrc-502-post");
        when(idempotencyService.acquire(eq(merchantId), eq("mrc-502-post"),
                eq(MerchantPaymentService.MERCHANT_PAYMENT_ENDPOINT), any()))
                .thenReturn(new IdempotencyAcquireResult.Acquired(recordId, "e".repeat(64)));
        when(walletLedgerClient.getAccount(customerWalletId))
                .thenReturn(account(customerWalletId, UUID.randomUUID(), null, "PERSONAL", "INR", "ACTIVE", "500.0000"));
        when(walletLedgerClient.getAccount(merchantWalletId))
                .thenReturn(account(merchantWalletId, ownerId, merchantId, "MERCHANT", "INR", "ACTIVE", "0.0000"));
        when(walletLedgerClient.getSystemAccount("SYSTEM_FEE_REVENUE", "INR"))
                .thenReturn(account(feeAccountId, null, null, "SYSTEM_FEE_REVENUE", "INR", "ACTIVE", "0.0000"));
        Payment[] stored = stubPaymentPersistence(paymentId, false);
        when(walletLedgerClient.postJournal(any()))
                .thenThrow(new PayFlowException(HttpStatus.BAD_GATEWAY, "POST_AMBIGUOUS", "Downstream Error", "502") {
                });

        assertThatThrownBy(() -> service.collect("mrc-502-post", new MerchantPaymentCommandRequest(
                merchantId, ownerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("100.00"), "INR", null)))
                .isInstanceOf(PayFlowException.class)
                .extracting("status", "errorCode")
                .containsExactly(HttpStatus.BAD_GATEWAY, "POST_AMBIGUOUS");

        assertThat(stored[0].getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        verify(idempotencyService, never()).markFailed(eq(recordId), any(), any());
        verify(idempotencyService, never()).markCompleted(eq(recordId), anyInt(), any());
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
            UUID id, UUID ownerId, UUID merchantId, String type, String currency, String status, String balance) {
        return new AccountSnapshot(
                id, "PFW-1", ownerId, merchantId, type, currency, new BigDecimal(balance), status, 0L, NOW);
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

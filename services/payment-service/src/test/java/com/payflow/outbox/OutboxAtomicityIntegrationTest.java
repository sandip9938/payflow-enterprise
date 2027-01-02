package com.payflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.payflow.outbox.service.OutboxService;
import com.payflow.payment.api.dto.MerchantPaymentCommandRequest;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.service.MerchantPaymentService;
import com.payflow.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxAtomicityIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private MerchantPaymentService merchantPaymentService;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
    void enqueueRequiresActiveTransaction() {
        assertThatThrownBy(() -> outboxService.enqueue(
                "PAYMENT", UUID.randomUUID(), "PAYMENT_SUCCEEDED", Map.of("ok", true)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(countOutbox()).isZero();
    }

    @Test
    void rolledBackPaymentLeavesZeroOutboxRows() {
        UUID paymentId = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            Payment p = new Payment(
                    "PAY-ROLLBACK-1", PaymentType.MERCHANT_PAYMENT,
                    UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null,
                    new BigDecimal("100.0000"), new BigDecimal("1.5000"), "INR", UUID.randomUUID(), null);
            p.markPending();
            p.markProcessing();
            p.markSucceeded(UUID.randomUUID());
            Payment saved = paymentRepository.saveAndFlush(p);
            outboxService.enqueue("PAYMENT", saved.getId(), "PAYMENT_SUCCEEDED", Map.of("paymentId", paymentId));
            throw new IllegalStateException("Simulated rollback after enqueue");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(countOutbox()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class)).isZero();
    }

    @Test
    void committedMerchantPaymentAtomicallyEnqueuesOutboxEvent() {
        UUID merchantId = UUID.randomUUID();
        UUID merchantOwnerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID customerWalletId = UUID.randomUUID();
        UUID feeAccountId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletLedgerClient.getAccount(customerWalletId)).thenReturn(new AccountSnapshot(
                customerWalletId, "PFW-C", UUID.randomUUID(), null, "PERSONAL", "INR",
                new BigDecimal("2000.0000"), "ACTIVE", 0L, now));
        when(walletLedgerClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-M", merchantOwnerId, merchantId, "MERCHANT", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletLedgerClient.getSystemAccount("SYSTEM_FEE_REVENUE", "INR")).thenReturn(new AccountSnapshot(
                feeAccountId, "PFW-F", null, null, "SYSTEM_FEE_REVENUE", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload p = inv.getArgument(0);
            return new JournalPostingResponse(
                    UUID.randomUUID(), p.referenceCode(), p.txType(), p.currency(), now, List.of());
        });

        var result = merchantPaymentService.collect("outbox-mrc-001", new MerchantPaymentCommandRequest(
                merchantId, merchantOwnerId, merchantWalletId, 150, customerWalletId,
                new BigDecimal("1000.00"), "INR", "Order outbox"));

        assertThat(result.status()).isEqualTo(201);
        assertThat(countOutbox()).isEqualTo(1);
        String eventType = jdbcTemplate.queryForObject("SELECT event_type FROM outbox_events", String.class);
        assertThat(eventType).isEqualTo("PAYMENT_SUCCEEDED");
        String status = jdbcTemplate.queryForObject("SELECT status FROM outbox_events", String.class);
        assertThat(status).isEqualTo("PENDING");
    }

    private int countOutbox() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class);
        return count == null ? 0 : count;
    }
}

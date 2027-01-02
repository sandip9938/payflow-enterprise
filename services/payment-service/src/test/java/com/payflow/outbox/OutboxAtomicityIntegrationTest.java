package com.payflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.outbox.config.PaymentOutboxProperties;
import com.payflow.outbox.domain.OutboxEvent;
import com.payflow.outbox.repository.OutboxEventRepository;
import com.payflow.outbox.service.OutboxService;
import com.payflow.outbox.service.PaymentOutboxRelay;
import com.payflow.payment.api.dto.MerchantPaymentCommandRequest;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.InternalClientProperties;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.service.MerchantPaymentService;
import com.payflow.support.AbstractIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

class OutboxAtomicityIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private PaymentOutboxProperties paymentOutboxProperties;

    @Autowired
    private InternalClientProperties clientProperties;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Clock clock;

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

    @Test
    void relayForwardsMerchantEventsRetriesOn500SkipsNonMerchantAndHonorsLease() throws IOException {
        AtomicInteger statusToReturn = new AtomicInteger(202);
        AtomicInteger hits = new AtomicInteger(0);
        AtomicReference<String> receivedToken = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/outbox/events", exchange -> {
            hits.incrementAndGet();
            receivedToken.set(exchange.getRequestHeaders().getFirst("X-Internal-Service-Token"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int code = statusToReturn.get();
            byte[] resp = (code < 300 ? "{\"duplicate\":false}" : "error").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            RestClient restClient = RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/")
                    .build();
            PaymentOutboxRelay relay = new PaymentOutboxRelay(
                    outboxEventRepository,
                    restClient,
                    clientProperties,
                    paymentOutboxProperties,
                    objectMapper,
                    clock,
                    transactionManager
            );
            TransactionTemplate tx = new TransactionTemplate(transactionManager);

            // 1. PAYMENT_SUCCEEDED relays with X-Internal-Service-Token and becomes PUBLISHED
            UUID merchantId = UUID.randomUUID();
            UUID paymentAggId = UUID.randomUUID();
            tx.executeWithoutResult(s -> outboxService.enqueue(
                    "PAYMENT", paymentAggId, "PAYMENT_SUCCEEDED",
                    Map.of("merchantId", merchantId.toString(), "amount", 100.00)));

            assertThat(relay.relayPendingBatch()).isEqualTo(1);
            assertThat(hits.get()).isEqualTo(1);
            assertThat(receivedToken.get()).isEqualTo(clientProperties.internalServiceToken());
            assertThat(receivedBody.get()).contains("PAYMENT_SUCCEEDED").contains(merchantId.toString());
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM outbox_events WHERE aggregate_id = ?", String.class, paymentAggId))
                    .isEqualTo("PUBLISHED");

            // 2. 500 response leaves event PENDING with future next_attempt_at and attempts = 1
            statusToReturn.set(500);
            UUID retryAggId = UUID.randomUUID();
            tx.executeWithoutResult(s -> outboxService.enqueue(
                    "PAYMENT", retryAggId, "REFUND_SUCCEEDED",
                    Map.of("merchantId", merchantId.toString(), "amount", 25.00)));
            Instant beforeRetry = Instant.now();
            assertThat(relay.relayPendingBatch()).isEqualTo(1);
            assertThat(hits.get()).isEqualTo(2);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM outbox_events WHERE aggregate_id = ?", String.class, retryAggId))
                    .isEqualTo("PENDING");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT attempts FROM outbox_events WHERE aggregate_id = ?", Integer.class, retryAggId))
                    .isEqualTo(1);
            Timestamp nextAttempt = jdbcTemplate.queryForObject(
                    "SELECT next_attempt_at FROM outbox_events WHERE aggregate_id = ?", Timestamp.class, retryAggId);
            assertThat(nextAttempt.toInstant()).isAfter(beforeRetry);

            // 3. TRANSFER_COMPLETED (no merchantId) is marked PUBLISHED without calling merchant-service
            UUID transferAggId = UUID.randomUUID();
            tx.executeWithoutResult(s -> outboxService.enqueue(
                    "PAYMENT", transferAggId, "TRANSFER_COMPLETED",
                    Map.of("paymentId", transferAggId.toString(), "amount", 50.00)));
            assertThat(relay.relayPendingBatch()).isEqualTo(1);
            assertThat(hits.get()).isEqualTo(2);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT status FROM outbox_events WHERE aggregate_id = ?", String.class, transferAggId))
                    .isEqualTo("PUBLISHED");

            // 4. PROCESSING event with active lease is skipped on overlapping poll
            UUID leasedAggId = UUID.randomUUID();
            tx.executeWithoutResult(s -> {
                OutboxEvent ev = outboxService.enqueue(
                        "PAYMENT", leasedAggId, "PAYMENT_SUCCEEDED",
                        Map.of("merchantId", merchantId.toString(), "amount", 10.00));
                ev.markProcessing(Instant.now().plusSeconds(30));
                outboxEventRepository.saveAndFlush(ev);
            });
            assertThat(relay.relayPendingBatch()).isZero();
            assertThat(hits.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    private int countOutbox() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM outbox_events", Integer.class);
        return count == null ? 0 : count;
    }
}

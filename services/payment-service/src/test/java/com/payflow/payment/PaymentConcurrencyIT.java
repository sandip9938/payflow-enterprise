package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.payment.api.dto.TransferRequest;
import com.payflow.payment.integration.KycLimitsClient;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.service.PaymentHttpResult;
import com.payflow.payment.service.TransferService;
import com.payflow.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Multi-threaded PostgreSQL 16 concurrency suite verifying double-spend prevention,
 * deadlock-free bidirectional transfers, and concurrent {@code Idempotency-Key} deduplication
 * through {@link TransferService} and {@code IdempotencyService}.
 *
 * <p>Authoritative PostgreSQL {@code SELECT ... FOR UPDATE} row-lock contention on the
 * {@code accounts} and {@code journal_transactions} tables is verified separately in
 * {@code wallet-ledger-service}'s {@code LedgerConcurrencyIntegrationTest}.
 */
@TestPropertySource(properties = {
        "payflow.fees.p2p-percent=0.00",
        "payflow.fees.p2p-flat-fee=0.00"
})
class PaymentConcurrencyIT extends AbstractIntegrationTest {

    @Autowired
    private TransferService transferService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private WalletLedgerClient walletLedgerClient;

    @MockitoBean
    private KycLimitsClient kycLimitsClient;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM audit_logs");
        jdbcTemplate.update("DELETE FROM risk_alerts");
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void tenConcurrentTransfersFrom500BalanceAllowExactlyTwoAndPreventDoubleSpend() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        Instant now = Instant.now();

        Map<UUID, BigDecimal> balances = new ConcurrentHashMap<>();
        balances.put(aliceWallet, new BigDecimal("500.0000"));
        balances.put(bobWallet, BigDecimal.ZERO.setScale(4));
        ReentrantLock ledgerLock = new ReentrantLock();
        AtomicInteger journalsCreated = new AtomicInteger();

        // Intentionally return the initial 500.0000 snapshot so all 10 threads pass the pre-check
        // and race directly against the serialized ledger posting step.
        when(walletLedgerClient.getAccount(aliceWallet)).thenReturn(
                snapshot(aliceWallet, aliceId, new BigDecimal("500.0000"), now));
        when(walletLedgerClient.getAccount(bobWallet)).thenReturn(
                snapshot(bobWallet, bobId, BigDecimal.ZERO.setScale(4), now));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(
                new KycLimitsSnapshot(aliceId, "TIER_1", "VERIFIED",
                        new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload payload = inv.getArgument(0);
            ledgerLock.lock();
            try {
                return applyTransferAtomically(payload, balances, journalsCreated);
            } finally {
                ledgerLock.unlock();
            }
        });

        int threads = 10;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        PaymentHttpResult result = transferService.transfer(
                                aliceId,
                                Set.of(RoleName.ROLE_USER),
                                "ds-race-key-" + idx,
                                new TransferRequest(aliceWallet, bobWallet, new BigDecimal("200.00"), "INR", null)
                        );
                        assertThat(result.status()).isEqualTo(201);
                        succeeded.incrementAndGet();
                    } catch (BusinessRuleException ex) {
                        assertThat(ex.getErrorCode()).isEqualTo("INSUFFICIENT_FUNDS");
                        insufficient.incrementAndGet();
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        }

        assertThat(succeeded.get()).isEqualTo(2);
        assertThat(insufficient.get()).isEqualTo(8);
        assertThat(journalsCreated.get()).isEqualTo(2);
        assertThat(balances.get(aliceWallet)).isEqualByComparingTo("100.0000");
        assertThat(balances.get(bobWallet)).isEqualByComparingTo("400.0000");

        assertThat(countPaymentsByStatus("SUCCEEDED")).isEqualTo(2);
        assertThat(countPaymentsByStatus("FAILED")).isEqualTo(8);
    }

    @Test
    void twentyBidirectionalSimultaneousTransfersCompleteDeadlockFreeAndConserveMoney() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        Instant now = Instant.now();

        Map<UUID, BigDecimal> balances = new ConcurrentHashMap<>();
        balances.put(aliceWallet, new BigDecimal("1000.0000"));
        balances.put(bobWallet, new BigDecimal("1000.0000"));
        ReentrantLock ledgerLock = new ReentrantLock();
        AtomicInteger journalsCreated = new AtomicInteger();

        when(walletLedgerClient.getAccount(aliceWallet)).thenReturn(
                snapshot(aliceWallet, aliceId, new BigDecimal("1000.0000"), now));
        when(walletLedgerClient.getAccount(bobWallet)).thenReturn(
                snapshot(bobWallet, bobId, new BigDecimal("1000.0000"), now));
        when(kycLimitsClient.getLimits(any(UUID.class))).thenAnswer(inv -> {
            UUID uid = inv.getArgument(0);
            return new KycLimitsSnapshot(uid, "TIER_1", "VERIFIED",
                    new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00"));
        });
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload payload = inv.getArgument(0);
            ledgerLock.lock();
            try {
                return applyTransferAtomically(payload, balances, journalsCreated);
            } finally {
                ledgerLock.unlock();
            }
        });

        int pairs = 10;
        int totalThreads = pairs * 2;
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(totalThreads)) {
            List<Future<Integer>> futures = new ArrayList<>(totalThreads);
            for (int i = 0; i < pairs; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    return transferService.transfer(
                            aliceId,
                            Set.of(RoleName.ROLE_USER),
                            "bi-a2b-" + idx,
                            new TransferRequest(aliceWallet, bobWallet, new BigDecimal("10.00"), "INR", null)
                    ).status();
                }));
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    return transferService.transfer(
                            bobId,
                            Set.of(RoleName.ROLE_USER),
                            "bi-b2a-" + idx,
                            new TransferRequest(bobWallet, aliceWallet, new BigDecimal("7.00"), "INR", null)
                    ).status();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<Integer> future : futures) {
                assertThat(future.get(20, TimeUnit.SECONDS)).isEqualTo(201);
            }
        }

        // Alice: 1000 - 10*10 + 10*7 = 970.0000; Bob: 1000 + 10*10 - 10*7 = 1030.0000
        assertThat(balances.get(aliceWallet)).isEqualByComparingTo("970.0000");
        assertThat(balances.get(bobWallet)).isEqualByComparingTo("1030.0000");
        assertThat(balances.get(aliceWallet).add(balances.get(bobWallet))).isEqualByComparingTo("2000.0000");
        assertThat(journalsCreated.get()).isEqualTo(20);
        assertThat(countPaymentsByStatus("SUCCEEDED")).isEqualTo(20);
    }

    @Test
    void fiveConcurrentIdenticalIdempotencyKeyRequestsCreateExactlyOneJournal() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID aliceWallet = UUID.randomUUID();
        UUID bobWallet = UUID.randomUUID();
        Instant now = Instant.now();

        Map<UUID, BigDecimal> balances = new ConcurrentHashMap<>();
        balances.put(aliceWallet, new BigDecimal("500.0000"));
        balances.put(bobWallet, BigDecimal.ZERO.setScale(4));
        ReentrantLock ledgerLock = new ReentrantLock();
        AtomicInteger journalsCreated = new AtomicInteger();

        when(walletLedgerClient.getAccount(aliceWallet)).thenReturn(
                snapshot(aliceWallet, aliceId, new BigDecimal("500.0000"), now));
        when(walletLedgerClient.getAccount(bobWallet)).thenReturn(
                snapshot(bobWallet, bobId, BigDecimal.ZERO.setScale(4), now));
        when(kycLimitsClient.getLimits(aliceId)).thenReturn(
                new KycLimitsSnapshot(aliceId, "TIER_1", "VERIFIED",
                        new BigDecimal("10000.00"), new BigDecimal("50000.00"), new BigDecimal("100000.00")));
        when(walletLedgerClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload payload = inv.getArgument(0);
            // Brief yield to maximize overlap while competing threads hit PostgreSQL unique constraint
            Thread.sleep(50);
            ledgerLock.lock();
            try {
                return applyTransferAtomically(payload, balances, journalsCreated);
            } finally {
                ledgerLock.unlock();
            }
        });

        int threads = 5;
        String sharedKey = "idem-race-5-threads";
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger createdOrReplayed = new AtomicInteger();
        AtomicInteger inProgressConflicts = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        PaymentHttpResult result = transferService.transfer(
                                aliceId,
                                Set.of(RoleName.ROLE_USER),
                                sharedKey,
                                new TransferRequest(aliceWallet, bobWallet, new BigDecimal("125.00"), "INR", "Same key")
                        );
                        assertThat(result.status()).isEqualTo(201);
                        createdOrReplayed.incrementAndGet();
                    } catch (ConflictException ex) {
                        assertThat(ex.getErrorCode()).isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS");
                        inProgressConflicts.incrementAndGet();
                    }
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        }

        assertThat(createdOrReplayed.get()).isGreaterThanOrEqualTo(1);
        assertThat(createdOrReplayed.get() + inProgressConflicts.get()).isEqualTo(threads);
        assertThat(journalsCreated.get()).isEqualTo(1);
        assertThat(balances.get(aliceWallet)).isEqualByComparingTo("375.0000");
        assertThat(balances.get(bobWallet)).isEqualByComparingTo("125.0000");
        assertThat(countPaymentsByStatus("SUCCEEDED")).isEqualTo(1);

        // Subsequent retry replays cached 201 without creating a second journal
        PaymentHttpResult replay = transferService.transfer(
                aliceId,
                Set.of(RoleName.ROLE_USER),
                sharedKey,
                new TransferRequest(aliceWallet, bobWallet, new BigDecimal("125.00"), "INR", "Same key")
        );
        assertThat(replay.status()).isEqualTo(201);
        assertThat(journalsCreated.get()).isEqualTo(1);
    }

    private static JournalPostingResponse applyTransferAtomically(
            JournalPostingPayload payload,
            Map<UUID, BigDecimal> balances,
            AtomicInteger journalsCreated
    ) {
        JournalPostingPayload.Leg debitLeg = payload.legs().get(0);
        JournalPostingPayload.Leg creditLeg = payload.legs().get(1);
        BigDecimal srcBalance = balances.get(debitLeg.accountId());
        if (srcBalance.compareTo(debitLeg.amount()) < 0) {
            throw new BusinessRuleException(
                    "INSUFFICIENT_FUNDS", "Insufficient Funds", "Wallet balance is insufficient.");
        }
        BigDecimal newSrc = srcBalance.subtract(debitLeg.amount());
        BigDecimal newDst = balances.get(creditLeg.accountId()).add(creditLeg.amount());
        balances.put(debitLeg.accountId(), newSrc);
        balances.put(creditLeg.accountId(), newDst);
        journalsCreated.incrementAndGet();
        Instant now = Instant.now();
        return new JournalPostingResponse(
                UUID.randomUUID(),
                payload.referenceCode(),
                payload.txType(),
                payload.currency(),
                now,
                List.of(
                        new JournalPostingResponse.Entry(UUID.randomUUID(), debitLeg.accountId(),
                                "DEBIT", debitLeg.amount(), newSrc, now),
                        new JournalPostingResponse.Entry(UUID.randomUUID(), creditLeg.accountId(),
                                "CREDIT", creditLeg.amount(), newDst, now)
                )
        );
    }

    private int countPaymentsByStatus(String status) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM payments WHERE status = ?", Integer.class, status);
        return count == null ? 0 : count;
    }

    private static AccountSnapshot snapshot(UUID id, UUID ownerId, BigDecimal balance, Instant now) {
        return new AccountSnapshot(
                id, "PFW-1", ownerId, null, "PERSONAL", "INR", balance, "ACTIVE", 0L, now);
    }
}

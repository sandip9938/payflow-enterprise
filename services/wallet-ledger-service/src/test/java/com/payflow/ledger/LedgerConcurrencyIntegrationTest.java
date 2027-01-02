package com.payflow.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountType;
import com.payflow.account.service.AccountService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.service.LedgerPostingCommand;
import com.payflow.ledger.service.LedgerPostingLeg;
import com.payflow.ledger.service.LedgerService;
import com.payflow.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Authoritative PostgreSQL 16 concurrency proof for {@link LedgerService} and
 * {@code AccountLockService} deterministic {@code SELECT ... FOR UPDATE} row locking.
 */
class LedgerConcurrencyIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private AccountService accountService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM ledger_entries");
        jdbcTemplate.update("DELETE FROM journal_transactions");
        jdbcTemplate.update("DELETE FROM accounts WHERE account_type NOT LIKE 'SYSTEM_%'");
        jdbcTemplate.update("UPDATE accounts SET status = 'ACTIVE', balance = 0.0000, version = 0 WHERE account_type LIKE 'SYSTEM_%'");
    }

    @Test
    void tenConcurrent200TransfersFrom500BalanceAllowExactlyTwoAndEndAt100() throws Exception {
        Account alice = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "DEP-DS-500", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("500.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("500.00"))
                )));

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
                        ledgerService.post(new LedgerPostingCommand(
                                "DS-TRF-" + idx, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                                List.of(
                                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("200.00")),
                                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("200.00"))
                                )));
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
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("100.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("400.0000");

        Integer transferJournals = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_transactions WHERE tx_type = 'P2P_TRANSFER'", Integer.class);
        assertThat(transferJournals).isEqualTo(2);
        assertLedgerReconciles(List.of(alice.getId(), bob.getId(), clearing.getId()));
    }

    @Test
    void twentySimultaneousBidirectionalTransfersCompleteWithoutDeadlocksAndConserveTotals() throws Exception {
        Account alice = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "DEP-BI-A", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("1000.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("1000.00"))
                )));
        ledgerService.post(new LedgerPostingCommand(
                "DEP-BI-B", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("1000.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("1000.00"))
                )));

        int pairs = 10;
        int totalThreads = pairs * 2;
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(totalThreads)) {
            List<Future<?>> futures = new ArrayList<>(totalThreads);
            for (int i = 0; i < pairs; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    ledgerService.post(new LedgerPostingCommand(
                            "BI20-A2B-" + idx, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                            List.of(
                                    new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("10.00")),
                                    new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("10.00"))
                            )));
                    return null;
                }));
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    ledgerService.post(new LedgerPostingCommand(
                            "BI20-B2A-" + idx, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                            List.of(
                                    new LedgerPostingLeg(bob.getId(), LedgerDirection.DEBIT, new BigDecimal("7.00")),
                                    new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("7.00"))
                            )));
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);
            }
        }

        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("970.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("1030.0000");
        assertThat(balanceOf(alice.getId()).add(balanceOf(bob.getId()))).isEqualByComparingTo("2000.0000");
        assertLedgerReconciles(List.of(alice.getId(), bob.getId(), clearing.getId()));
    }

    @Test
    void fiveConcurrentDuplicateReferencePostingsCreateExactlyOneJournal() throws Exception {
        Account alice = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "DEP-IDEM-5", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("500.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("500.00"))
                )));

        int threads = 5;
        String sharedRef = "SAME-REF-5";
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>(threads);
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        ledgerService.post(new LedgerPostingCommand(
                                sharedRef, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                                List.of(
                                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("100.00")),
                                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00"))
                                )));
                        succeeded.incrementAndGet();
                    } catch (ConflictException ex) {
                        assertThat(ex.getErrorCode()).isEqualTo("DUPLICATE_JOURNAL_REFERENCE");
                        conflicts.incrementAndGet();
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

        assertThat(succeeded.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(4);
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("400.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("100.0000");

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM journal_transactions WHERE reference_code = ?", Integer.class, sharedRef);
        assertThat(count).isEqualTo(1);
        assertLedgerReconciles(List.of(alice.getId(), bob.getId(), clearing.getId()));
    }

    private void assertLedgerReconciles(List<UUID> accountIds) {
        for (UUID accountId : accountIds) {
            BigDecimal ledgerSum = jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END), 0)
                    FROM ledger_entries WHERE account_id = ?
                    """, BigDecimal.class, accountId);
            assertThat(balanceOf(accountId)).isEqualByComparingTo(ledgerSum);
        }
        BigDecimal globalNet = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END), 0)
                FROM ledger_entries
                """, BigDecimal.class);
        assertThat(globalNet).isEqualByComparingTo("0.0000");
    }

    private BigDecimal balanceOf(UUID accountId) {
        return jdbcTemplate.queryForObject(
                "SELECT balance FROM accounts WHERE id = ?", BigDecimal.class, accountId);
    }
}

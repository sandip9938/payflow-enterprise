package com.payflow.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.repository.AccountRepository;
import com.payflow.account.service.AccountLockService;
import com.payflow.account.service.AccountService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.domain.LedgerEntry;
import com.payflow.ledger.repository.LedgerEntryRepository;
import com.payflow.ledger.service.LedgerPostingCommand;
import com.payflow.ledger.service.LedgerPostingLeg;
import com.payflow.ledger.service.LedgerPostingResult;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;

class LedgerServiceIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountLockService accountLockService;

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
    void accountLockServiceRequiresActiveTransaction() {
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");
        assertThatThrownBy(() -> accountLockService.lockAccounts(List.of(clearing.getId())))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void depositAndMultiLegFeeSplitPersistExactBalancesAndSnapshots() {
        UUID aliceOwner = UUID.randomUUID();
        UUID bobOwner = UUID.randomUUID();
        Account alice = accountService.provisionPersonalWallet(aliceOwner, "INR").account();
        Account bob = accountService.provisionPersonalWallet(bobOwner, "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");
        Account feeRevenue = accountService.getSystemAccount(AccountType.SYSTEM_FEE_REVENUE, "INR");

        // Top up Alice 500.0000 from SYSTEM_CLEARING (system account goes negative)
        LedgerPostingResult deposit = ledgerService.post(new LedgerPostingCommand(
                "DEP-001",
                JournalTxType.DEPOSIT,
                "INR",
                "Initial deposit",
                null,
                aliceOwner,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("500.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("500.00"))
                )
        ));
        assertThat(deposit.entries()).hasSize(2);
        assertThat(balanceOf(clearing.getId())).isEqualByComparingTo("-500.0000");
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("500.0000");

        // Multi-leg P2P transfer with fee: Alice DEBIT 102, Bob CREDIT 100, SYSTEM_FEE_REVENUE CREDIT 2
        LedgerPostingResult transfer = ledgerService.post(new LedgerPostingCommand(
                "P2P-001",
                JournalTxType.P2P_TRANSFER,
                "INR",
                "Alice to Bob with fee",
                null,
                aliceOwner,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("102.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(feeRevenue.getId(), LedgerDirection.CREDIT, new BigDecimal("2.00"))
                )
        ));

        assertThat(transfer.entries()).extracting(LedgerEntry::getBalanceAfter)
                .containsExactly(
                        new BigDecimal("398.0000"),
                        new BigDecimal("100.0000"),
                        new BigDecimal("2.0000"));
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("398.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("100.0000");
        assertThat(balanceOf(feeRevenue.getId())).isEqualByComparingTo("2.0000");

        // Compensating refund linked to original journal
        LedgerPostingResult refund = ledgerService.post(new LedgerPostingCommand(
                "REF-001",
                JournalTxType.REFUND,
                "INR",
                "Full principal refund",
                transfer.journal().getId(),
                bobOwner,
                List.of(
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.DEBIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00"))
                )
        ));
        assertThat(refund.journal().getOriginalJournalId()).isEqualTo(transfer.journal().getId());
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("498.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("0.0000");

        // Global double-entry invariant: SUM(DEBIT) == SUM(CREDIT)
        BigDecimal netGlobal = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END), 0)
                FROM ledger_entries
                """, BigDecimal.class);
        assertThat(netGlobal).isEqualByComparingTo("0.0000");

        // Read-only repository retrieval returns persisted immutable entries
        assertThat(ledgerEntryRepository.findAllByJournalIdOrderByCreatedAtAscIdAsc(transfer.journal().getId()))
                .hasSize(3);
    }

    @Test
    void multipleLegsOnSameAccountRecordSequentialBalanceAfterSnapshots() {
        UUID aliceOwner = UUID.randomUUID();
        Account alice = accountService.provisionPersonalWallet(aliceOwner, "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "DEP-SAME-1", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00"))
                )));

        LedgerPostingResult result = ledgerService.post(new LedgerPostingCommand(
                "SAME-ACC-1", JournalTxType.P2P_TRANSFER, "INR", "Two debits from Alice", null, null,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("30.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("20.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("50.00"))
                )));

        assertThat(result.entries()).extracting(LedgerEntry::getBalanceAfter)
                .containsExactly(
                        new BigDecimal("70.0000"),
                        new BigDecimal("50.0000"),
                        new BigDecimal("50.0000"));
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("50.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("50.0000");

        // Verify deterministic PostgreSQL ordering on both journal and account statement queries
        assertThat(ledgerEntryRepository.findAllByJournalIdOrderByCreatedAtAscIdAsc(result.journal().getId()))
                .extracting(LedgerEntry::getBalanceAfter)
                .containsExactly(
                        new BigDecimal("70.0000"),
                        new BigDecimal("50.0000"),
                        new BigDecimal("50.0000"));

        assertThat(ledgerEntryRepository.findAllByAccountIdOrderByCreatedAtDescIdDesc(alice.getId()))
                .extracting(LedgerEntry::getBalanceAfter)
                .containsExactly(
                        new BigDecimal("50.0000"),
                        new BigDecimal("70.0000"),
                        new BigDecimal("100.0000"));
    }

    @Test
    void invalidUnbalancedInsufficientFrozenAndDuplicatePostingsRollBackWithoutPartialWrites() {
        UUID aliceOwner = UUID.randomUUID();
        Account alice = accountService.provisionPersonalWallet(aliceOwner, "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account aliceUsd = accountService.provisionPersonalWallet(aliceOwner, "USD").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        LedgerPostingResult originalDeposit = ledgerService.post(new LedgerPostingCommand(
                "DEP-RB-1", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("50.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("50.00"))
                )));

        Account closedWallet = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        accountService.updateAccountStatus(closedWallet.getId(), UUID.randomUUID(), AccountStatus.CLOSED, null);

        Account bobUsd = accountService.provisionPersonalWallet(UUID.randomUUID(), "USD").account();

        int journalsBefore = count("journal_transactions");
        int entriesBefore = count("ledger_entries");
        Long aliceVersionBefore = accountRepository.findById(alice.getId()).orElseThrow().getVersion();

        // Unbalanced
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "UNBAL-1", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("9.00"))
                ))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("UNBALANCED_JOURNAL");

        // Insufficient funds (must roll back flushed journal_transactions row as well)
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "INSUFF-1", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("50.01")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("50.01"))
                ))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("INSUFFICIENT_FUNDS");

        // Duplicate reference code
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "DEP-RB-1", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("1.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("1.00"))
                ))))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("DUPLICATE_JOURNAL_REFERENCE");

        // Currency mismatch
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "CUR-MISMATCH-1", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(aliceUsd.getId(), LedgerDirection.DEBIT, new BigDecimal("1.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("1.00"))
                ))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("CURRENCY_MISMATCH");

        // Cross-currency originalJournalId (USD refund referencing INR deposit)
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-CROSS-CUR-1", JournalTxType.REFUND, "USD", null, originalDeposit.journal().getId(), null,
                List.of(
                        new LedgerPostingLeg(aliceUsd.getId(), LedgerDirection.DEBIT, new BigDecimal("1.00")),
                        new LedgerPostingLeg(bobUsd.getId(), LedgerDirection.CREDIT, new BigDecimal("1.00"))
                ))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("CURRENCY_MISMATCH");

        // Closed account
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "CLOSED-1", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(closedWallet.getId(), LedgerDirection.CREDIT, new BigDecimal("10.00"))
                ))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        // Frozen wallet
        accountService.updateAccountStatus(bob.getId(), UUID.randomUUID(), AccountStatus.FROZEN, null);
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "FROZEN-1", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("10.00"))
                ))))
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo("ACCOUNT_NOT_ACTIVE");

        assertThat(count("journal_transactions")).isEqualTo(journalsBefore);
        assertThat(count("ledger_entries")).isEqualTo(entriesBefore);
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("50.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("0.0000");
        assertThat(balanceOf(closedWallet.getId())).isEqualByComparingTo("0.0000");
        assertThat(accountRepository.findById(alice.getId()).orElseThrow().getVersion())
                .isEqualTo(aliceVersionBefore);
    }

    @Test
    void concurrentDuplicateReferenceCodeAcrossDisjointAccountsAllowsExactlyOne() throws Exception {
        Account alice = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account carol = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account dave = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "DEP-DUP-A", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00"))
                )));
        ledgerService.post(new LedgerPostingCommand(
                "DEP-DUP-C", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(carol.getId(), LedgerDirection.CREDIT, new BigDecimal("100.00"))
                )));

        String sharedRef = "RACE-REF-001";
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<String> abFuture = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    ledgerService.post(new LedgerPostingCommand(
                            sharedRef, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                            List.of(
                                    new LedgerPostingLeg(alice.getId(), LedgerDirection.DEBIT, new BigDecimal("25.00")),
                                    new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("25.00"))
                            )));
                    return "AB_WON";
                } catch (ConflictException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo("DUPLICATE_JOURNAL_REFERENCE");
                    return "CONFLICT";
                }
            });
            Future<String> cdFuture = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    ledgerService.post(new LedgerPostingCommand(
                            sharedRef, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                            List.of(
                                    new LedgerPostingLeg(carol.getId(), LedgerDirection.DEBIT, new BigDecimal("40.00")),
                                    new LedgerPostingLeg(dave.getId(), LedgerDirection.CREDIT, new BigDecimal("40.00"))
                            )));
                    return "CD_WON";
                } catch (ConflictException ex) {
                    assertThat(ex.getErrorCode()).isEqualTo("DUPLICATE_JOURNAL_REFERENCE");
                    return "CONFLICT";
                }
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            String abOutcome = abFuture.get(10, TimeUnit.SECONDS);
            String cdOutcome = cdFuture.get(10, TimeUnit.SECONDS);

            assertThat(List.of(abOutcome, cdOutcome)).containsOnlyOnce("CONFLICT");

            Integer journalCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM journal_transactions WHERE reference_code = ?",
                    Integer.class, sharedRef);
            assertThat(journalCount).isEqualTo(1);

            UUID winningJournalId = jdbcTemplate.queryForObject(
                    "SELECT id FROM journal_transactions WHERE reference_code = ?",
                    UUID.class, sharedRef);
            assertThat(ledgerEntryRepository.findAllByJournalIdOrderByCreatedAtAscIdAsc(winningJournalId))
                    .hasSize(2);

            if ("AB_WON".equals(abOutcome)) {
                assertThat(balanceOf(alice.getId())).isEqualByComparingTo("75.0000");
                assertThat(balanceOf(bob.getId())).isEqualByComparingTo("25.0000");
                assertThat(balanceOf(carol.getId())).isEqualByComparingTo("100.0000");
                assertThat(balanceOf(dave.getId())).isEqualByComparingTo("0.0000");
            } else {
                assertThat(balanceOf(alice.getId())).isEqualByComparingTo("100.0000");
                assertThat(balanceOf(bob.getId())).isEqualByComparingTo("0.0000");
                assertThat(balanceOf(carol.getId())).isEqualByComparingTo("60.0000");
                assertThat(balanceOf(dave.getId())).isEqualByComparingTo("40.0000");
            }
        }

        BigDecimal globalNet = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END), 0)
                FROM ledger_entries
                """, BigDecimal.class);
        assertThat(globalNet).isEqualByComparingTo("0.0000");
    }

    @Test
    void concurrentOppositeDirectionTransfersCompleteDeadlockFreeAndPreserveExactTotals() throws Exception {
        Account alice = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account bob = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        ledgerService.post(new LedgerPostingCommand(
                "DEP-CONC-A", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("1000.00")),
                        new LedgerPostingLeg(alice.getId(), LedgerDirection.CREDIT, new BigDecimal("1000.00"))
                )));
        ledgerService.post(new LedgerPostingCommand(
                "DEP-CONC-B", JournalTxType.DEPOSIT, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(clearing.getId(), LedgerDirection.DEBIT, new BigDecimal("1000.00")),
                        new LedgerPostingLeg(bob.getId(), LedgerDirection.CREDIT, new BigDecimal("1000.00"))
                )));

        int pairs = 10;
        int workers = 8;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(workers)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < pairs; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    ledgerService.post(new LedgerPostingCommand(
                            "A2B-" + idx, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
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
                            "B2A-" + idx, JournalTxType.P2P_TRANSFER, "INR", null, null, null,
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
                future.get(15, TimeUnit.SECONDS);
            }
        }

        // Alice: 1000 - 10*10 + 10*7 = 970.0000; Bob: 1000 + 10*10 - 10*7 = 1030.0000
        assertThat(balanceOf(alice.getId())).isEqualByComparingTo("970.0000");
        assertThat(balanceOf(bob.getId())).isEqualByComparingTo("1030.0000");
        assertThat(balanceOf(alice.getId()).add(balanceOf(bob.getId()))).isEqualByComparingTo("2000.0000");

        // Reconcile cached balances against immutable ledger_entries sums
        for (UUID accountId : List.of(alice.getId(), bob.getId(), clearing.getId())) {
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

    private int count(String table) {
        Integer result = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return result == null ? 0 : result;
    }
}

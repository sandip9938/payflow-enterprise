package com.payflow.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.repository.AccountRepository;
import com.payflow.account.service.AccountProvisioningResult;
import com.payflow.account.service.AccountService;
import com.payflow.account.service.InternalServiceTokenVerifier;
import com.payflow.support.AbstractIntegrationTest;
import java.math.BigDecimal;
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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfigureMockMvc
class AccountAndLedgerSchemaIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_INTERNAL_TOKEN = "payflow-test-only-internal-service-token";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountService accountService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUpNonSystemRows() {
        jdbcTemplate.update("DELETE FROM ledger_entries");
        jdbcTemplate.update("DELETE FROM journal_transactions");
        jdbcTemplate.update("DELETE FROM accounts WHERE account_type NOT LIKE 'SYSTEM_%'");
        jdbcTemplate.update("UPDATE accounts SET balance = 0.0000 WHERE account_type LIKE 'SYSTEM_%'");
    }

    @Test
    void flywaySeedsSystemAccountsIdempotentlyAndCreatesCompositeLedgerIndex() {
        Boolean v4Applied = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '4'",
                Boolean.class);
        assertThat(v4Applied).isTrue();

        // Re-running seed INSERT must be a no-op
        jdbcTemplate.update("""
                INSERT INTO accounts (account_number, owner_user_id, merchant_id, account_type, currency, balance, status, version)
                VALUES
                    ('SYS-CLEARING-INR', NULL, NULL, 'SYSTEM_CLEARING', 'INR', 0.0000, 'ACTIVE', 0),
                    ('SYS-FEE-REVENUE-INR', NULL, NULL, 'SYSTEM_FEE_REVENUE', 'INR', 0.0000, 'ACTIVE', 0),
                    ('SYS-SETTLEMENT-INR', NULL, NULL, 'SYSTEM_SETTLEMENT', 'INR', 0.0000, 'ACTIVE', 0)
                ON CONFLICT (account_number) DO NOTHING
                """);

        Integer systemCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts WHERE account_type LIKE 'SYSTEM_%' AND currency = 'INR'",
                Integer.class);
        assertThat(systemCount).isEqualTo(3);

        for (AccountType type : List.of(
                AccountType.SYSTEM_CLEARING, AccountType.SYSTEM_FEE_REVENUE, AccountType.SYSTEM_SETTLEMENT)) {
            Account account = accountService.getSystemAccount(type, "INR");
            assertThat(account.getBalance()).isEqualByComparingTo("0.0000");
            assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
            assertThat(account.getVersion()).isEqualTo(0L);
        }

        String indexDef = jdbcTemplate.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE tablename = 'ledger_entries' AND indexname = 'idx_ledger_entries_account_created_at'",
                String.class);
        assertThat(indexDef).contains("(account_id, created_at DESC)");
    }

    @Test
    void databaseRejectsNegativeBalanceOnNonSystemAccountsAndAllowsOnSystemAccounts() {
        UUID ownerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO accounts (account_number, owner_user_id, account_type, currency, balance, status, version)
                VALUES (?, ?, 'PERSONAL', 'INR', -0.0001, 'ACTIVE', 0)
                """,
                "PFW-P-NEG-TEST-1", ownerId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_accounts_non_negative_balance");

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO accounts (account_number, merchant_id, account_type, currency, balance, status, version)
                VALUES (?, ?, 'MERCHANT', 'INR', -10.0000, 'ACTIVE', 0)
                """,
                "PFW-M-NEG-TEST-1", merchantId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_accounts_non_negative_balance");

        int updated = jdbcTemplate.update(
                "UPDATE accounts SET balance = -500.0000 WHERE account_number = 'SYS-CLEARING-INR'");
        assertThat(updated).isEqualTo(1);
    }

    @Test
    void partialUniqueIndexPreventsDuplicatePersonalWalletPerOwnerAndCurrency() {
        UUID ownerId = UUID.randomUUID();

        jdbcTemplate.update(
                """
                INSERT INTO accounts (account_number, owner_user_id, account_type, currency, balance, status, version)
                VALUES (?, ?, 'PERSONAL', 'INR', 0.0000, 'ACTIVE', 0)
                """,
                "PFW-P-DUP-TEST-1", ownerId);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO accounts (account_number, owner_user_id, account_type, currency, balance, status, version)
                VALUES (?, ?, 'PERSONAL', 'INR', 0.0000, 'ACTIVE', 0)
                """,
                "PFW-P-DUP-TEST-2", ownerId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ux_accounts_personal_owner_currency");

        // Different currency for the same user must succeed
        int usdInserted = jdbcTemplate.update(
                """
                INSERT INTO accounts (account_number, owner_user_id, account_type, currency, balance, status, version)
                VALUES (?, ?, 'PERSONAL', 'USD', 0.0000, 'ACTIVE', 0)
                """,
                "PFW-P-DUP-TEST-USD", ownerId);
        assertThat(usdInserted).isEqualTo(1);
    }

    @Test
    void ledgerEntriesAndJournalTransactionsEnforceIntegrityConstraints() {
        UUID clearingId = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR").getId();
        UUID journalId = UUID.randomUUID();

        jdbcTemplate.update(
                """
                INSERT INTO journal_transactions (id, reference_code, tx_type, currency, description)
                VALUES (?, 'JRN-REF-001', 'DEPOSIT', 'INR', 'Test deposit journal')
                """,
                journalId);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO journal_transactions (reference_code, tx_type, currency)
                VALUES ('JRN-REF-001', 'DEPOSIT', 'INR')
                """))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_journal_transactions_reference_code");

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO ledger_entries (journal_id, account_id, direction, amount, balance_after)
                VALUES (?, ?, 'DEBIT', 0.0000, 0.0000)
                """,
                journalId, clearingId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_ledger_entries_amount_positive");

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO ledger_entries (journal_id, account_id, direction, amount, balance_after)
                VALUES (?, ?, 'SIDEWAYS', 10.0000, 10.0000)
                """,
                journalId, clearingId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_ledger_entries_direction");
    }

    @Test
    void provisioningCreatesActiveInrWalletIdempotentlyAndIncrementsOptimisticVersion() throws Exception {
        UUID ownerId = UUID.randomUUID();
        String body = """
                {"ownerUserId":"%s","currency":"INR"}
                """.formatted(ownerId);

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(ownerId.toString()))
                .andExpect(jsonPath("$.accountType").value("PERSONAL"))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.balance").value(0.0))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(0));

        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));

        Account saved = accountRepository
                .findByOwnerUserIdAndAccountTypeAndCurrency(ownerId, AccountType.PERSONAL, "INR")
                .orElseThrow();
        assertThat(saved.getBalance()).isEqualByComparingTo(BigDecimal.ZERO.setScale(4));
        saved.updateStatus(AccountStatus.FROZEN);
        Account updated = accountRepository.saveAndFlush(saved);
        assertThat(updated.getVersion()).isEqualTo(1L);
    }

    @Test
    void concurrentPersonalWalletProvisioningCreatesExactlyOneAccount() throws Exception {
        UUID ownerId = UUID.randomUUID();
        int threads = 5;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<AccountProvisioningResult>> futures = java.util.stream.IntStream.range(0, threads)
                    .mapToObj(i -> executor.submit(() -> {
                        ready.countDown();
                        assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                        return accountService.provisionPersonalWallet(ownerId, "INR");
                    }))
                    .toList();

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<AccountProvisioningResult> results = new java.util.ArrayList<>();
            for (Future<AccountProvisioningResult> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }

            long createdCount = results.stream().filter(AccountProvisioningResult::created).count();
            assertThat(createdCount).isEqualTo(1);
            assertThat(results).extracting(r -> r.account().getId()).containsOnly(results.get(0).account().getId());
        }

        Integer dbCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM accounts WHERE owner_user_id = ? AND account_type = 'PERSONAL' AND currency = 'INR'",
                Integer.class,
                ownerId);
        assertThat(dbCount).isEqualTo(1);
    }

    @Test
    void provisioningInsideOuterTransactionDoesNotPoisonOuterTransaction() {
        UUID existingOwnerId = UUID.randomUUID();
        AccountProvisioningResult created = accountService.provisionPersonalWallet(existingOwnerId, "INR");
        assertThat(created.created()).isTrue();

        TransactionTemplate outerTx = new TransactionTemplate(transactionManager);
        AccountProvisioningResult result = outerTx.execute(status -> {
            AccountProvisioningResult replay = accountService.provisionPersonalWallet(existingOwnerId, "INR");
            assertThat(status.isRollbackOnly()).isFalse();
            return replay;
        });

        assertThat(result).isNotNull();
        assertThat(result.created()).isFalse();
        assertThat(result.account().getId()).isEqualTo(created.account().getId());
    }
}

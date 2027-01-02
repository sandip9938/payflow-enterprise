package com.payflow.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.repository.AccountRepository;
import com.payflow.common.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository accountRepository;

    private RecordingTransactionManager transactionManager;
    private AccountService accountService;
    private AccountNumberGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new AccountNumberGenerator();
        AccountProvisioningProperties properties = new AccountProvisioningProperties("INR");
        transactionManager = new RecordingTransactionManager();
        accountService = new AccountService(accountRepository, generator, properties, transactionManager);
    }

    @Test
    void provisionPersonalWalletUsesDefaultCurrencyAndRequiresNewTransaction() {
        UUID ownerId = UUID.randomUUID();
        when(accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(ownerId, AccountType.PERSONAL, "INR"))
                .thenReturn(Optional.empty());
        when(accountRepository.saveAndFlush(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        AccountProvisioningResult result = accountService.provisionPersonalWallet(ownerId);

        assertThat(result.created()).isTrue();
        Account account = result.account();
        assertThat(account.getAccountNumber()).isEqualTo(generator.forPersonalWallet(ownerId, "INR"));
        assertThat(account.getOwnerUserId()).isEqualTo(ownerId);
        assertThat(account.getAccountType()).isEqualTo(AccountType.PERSONAL);
        assertThat(account.getCurrency()).isEqualTo("INR");
        assertThat(account.getBalance()).isEqualByComparingTo("0.0000");
        assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);

        assertThat(transactionManager.recordedDefinitions).hasSize(1);
        assertThat(transactionManager.recordedDefinitions.get(0).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(0).isReadOnly()).isFalse();
    }

    @Test
    void provisionPersonalWalletReturnsExistingAccountIdempotently() {
        UUID ownerId = UUID.randomUUID();
        Account existing = Account.createPersonal(generator.forPersonalWallet(ownerId, "INR"), ownerId, "INR");
        when(accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(ownerId, AccountType.PERSONAL, "INR"))
                .thenReturn(Optional.of(existing));

        AccountProvisioningResult result = accountService.provisionPersonalWallet(ownerId, null);

        assertThat(result.created()).isFalse();
        assertThat(result.account()).isSameAs(existing);
        verify(accountRepository, never()).saveAndFlush(any(Account.class));
        assertThat(transactionManager.recordedDefinitions).isEmpty();
    }

    @Test
    void provisionPersonalWalletRecoversFromConcurrentUniqueConstraintViolationInFreshReadTx() {
        UUID ownerId = UUID.randomUUID();
        Account winner = Account.createPersonal(generator.forPersonalWallet(ownerId, "INR"), ownerId, "INR");
        when(accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(ownerId, AccountType.PERSONAL, "INR"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(accountRepository.saveAndFlush(any(Account.class))).thenThrow(
                new DataIntegrityViolationException(
                        "duplicate key value violates unique constraint \"ux_accounts_personal_owner_currency\""));

        AccountProvisioningResult result = accountService.provisionPersonalWallet(ownerId, "INR");

        assertThat(result.created()).isFalse();
        assertThat(result.account()).isSameAs(winner);
        assertThat(transactionManager.recordedDefinitions).hasSize(2);
        assertThat(transactionManager.recordedDefinitions.get(0).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(0).isReadOnly()).isFalse();
        assertThat(transactionManager.recordedDefinitions.get(1).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(1).isReadOnly()).isTrue();
    }

    @Test
    void provisionPersonalWalletRethrowsUnrelatedConstraintViolation() {
        UUID ownerId = UUID.randomUUID();
        when(accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(ownerId, AccountType.PERSONAL, "INR"))
                .thenReturn(Optional.empty());
        when(accountRepository.saveAndFlush(any(Account.class))).thenThrow(
                new DataIntegrityViolationException("violates check constraint \"chk_accounts_currency_iso\""));

        assertThatThrownBy(() -> accountService.provisionPersonalWallet(ownerId, "INR"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(transactionManager.recordedDefinitions).hasSize(1);
    }

    @Test
    void provisionMerchantWalletCreatesActiveZeroBalanceAccountInRequiresNewTx() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        when(accountRepository.findByMerchantIdAndAccountTypeAndCurrency(merchantId, AccountType.MERCHANT, "INR"))
                .thenReturn(Optional.empty());
        when(accountRepository.saveAndFlush(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        AccountProvisioningResult result = accountService.provisionMerchantWallet(merchantId, ownerId, null);

        assertThat(result.created()).isTrue();
        Account account = result.account();
        assertThat(account.getAccountNumber()).isEqualTo(generator.forMerchantWallet(merchantId, "INR"));
        assertThat(account.getMerchantId()).isEqualTo(merchantId);
        assertThat(account.getOwnerUserId()).isEqualTo(ownerId);
        assertThat(account.getAccountType()).isEqualTo(AccountType.MERCHANT);
        assertThat(account.getCurrency()).isEqualTo("INR");
        assertThat(account.getBalance()).isEqualByComparingTo("0.0000");
        assertThat(account.getStatus()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(transactionManager.recordedDefinitions).hasSize(1);
        assertThat(transactionManager.recordedDefinitions.get(0).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Test
    void provisionMerchantWalletReturnsExistingIdempotently() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Account existing = Account.createMerchant(
                generator.forMerchantWallet(merchantId, "USD"), merchantId, ownerId, "USD");
        when(accountRepository.findByMerchantIdAndAccountTypeAndCurrency(merchantId, AccountType.MERCHANT, "USD"))
                .thenReturn(Optional.of(existing));

        AccountProvisioningResult result = accountService.provisionMerchantWallet(merchantId, ownerId, "usd");

        assertThat(result.created()).isFalse();
        assertThat(result.account()).isSameAs(existing);
        verify(accountRepository, never()).saveAndFlush(any(Account.class));
        assertThat(transactionManager.recordedDefinitions).isEmpty();
    }

    @Test
    void provisionMerchantWalletRecoversFromConcurrentUniqueConstraintViolationAndRethrowsUnrelated() {
        UUID merchantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Account winner = Account.createMerchant(
                generator.forMerchantWallet(merchantId, "INR"), merchantId, ownerId, "INR");

        when(accountRepository.findByMerchantIdAndAccountTypeAndCurrency(merchantId, AccountType.MERCHANT, "INR"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(accountRepository.saveAndFlush(any(Account.class))).thenThrow(
                new DataIntegrityViolationException(
                        "duplicate key value violates unique constraint \"ux_accounts_merchant_currency\""));

        AccountProvisioningResult result = accountService.provisionMerchantWallet(merchantId, ownerId, "INR");

        assertThat(result.created()).isFalse();
        assertThat(result.account()).isSameAs(winner);
        assertThat(transactionManager.recordedDefinitions).hasSize(2);
        assertThat(transactionManager.recordedDefinitions.get(0).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(1).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(1).isReadOnly()).isTrue();

        when(accountRepository.findByMerchantIdAndAccountTypeAndCurrency(merchantId, AccountType.MERCHANT, "INR"))
                .thenReturn(Optional.empty());
        when(accountRepository.saveAndFlush(any(Account.class))).thenThrow(
                new DataIntegrityViolationException("violates check constraint \"chk_accounts_owner_shape\""));

        assertThatThrownBy(() -> accountService.provisionMerchantWallet(merchantId, ownerId, "INR"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void getSystemAccountValidatesTypeAndReturnsAccountOrNotFound() {
        Account clearing = new Account(
                "SYS-CLEARING-INR", null, null, AccountType.SYSTEM_CLEARING, "INR",
                BigDecimal.ZERO, AccountStatus.ACTIVE);
        when(accountRepository.findByAccountTypeAndCurrency(AccountType.SYSTEM_CLEARING, "INR"))
                .thenReturn(Optional.of(clearing));

        assertThat(accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "inr")).isSameAs(clearing);

        when(accountRepository.findByAccountTypeAndCurrency(AccountType.SYSTEM_CLEARING, "USD"))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "USD"))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThatThrownBy(() -> accountService.getSystemAccount(AccountType.PERSONAL, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static final class RecordingTransactionManager implements PlatformTransactionManager {

        private final List<TransactionDefinition> recordedDefinitions = new ArrayList<>();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            recordedDefinitions.add(definition);
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            // no-op for unit test
        }

        @Override
        public void rollback(TransactionStatus status) {
            // no-op for unit test
        }
    }
}

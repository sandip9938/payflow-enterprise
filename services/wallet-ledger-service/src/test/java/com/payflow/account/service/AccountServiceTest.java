package com.payflow.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.repository.AccountRepository;
import com.payflow.account.security.RoleName;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    @Mock
    private AccountAuditClient auditClient;

    private RecordingTransactionManager transactionManager;
    private AccountService accountService;
    private AccountNumberGenerator generator;

    @BeforeEach
    void setUp() {
        generator = new AccountNumberGenerator();
        AccountProvisioningProperties properties = new AccountProvisioningProperties("INR");
        transactionManager = new RecordingTransactionManager();
        accountService = new AccountService(accountRepository, generator, properties, auditClient, transactionManager);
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

    @Test
    void listAccountsForUserDelegatesToRepository() {
        UUID userId = UUID.randomUUID();
        Account wallet = Account.createPersonal(generator.forPersonalWallet(userId, "INR"), userId, "INR");
        when(accountRepository.findAllByOwnerUserIdOrderByCreatedAtAscIdAsc(userId)).thenReturn(List.of(wallet));

        assertThat(accountService.listAccountsForUser(userId)).containsExactly(wallet);
        verify(accountRepository).findAllByOwnerUserIdOrderByCreatedAtAscIdAsc(userId);
    }

    @Test
    void getAccountForCallerEnforcesOwnershipWhileAllowingAdminAndAuditor() {
        UUID accountId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        Account ownerWallet = Account.createPersonal(generator.forPersonalWallet(ownerId, "INR"), ownerId, "INR");
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(ownerWallet));

        assertThat(accountService.getAccountForCaller(accountId, ownerId, Set.of(RoleName.ROLE_USER)))
                .isSameAs(ownerWallet);
        assertThat(accountService.getAccountForCaller(accountId, otherUserId, Set.of(RoleName.ROLE_ADMIN)))
                .isSameAs(ownerWallet);
        assertThat(accountService.getAccountForCaller(accountId, otherUserId, Set.of(RoleName.ROLE_AUDITOR)))
                .isSameAs(ownerWallet);

        assertThatThrownBy(() -> accountService.getAccountForCaller(
                accountId, otherUserId, Set.of(RoleName.ROLE_USER)))
                .isInstanceOf(ForbiddenOperationException.class);

        UUID missingId = UUID.randomUUID();
        when(accountRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> accountService.getAccountForCaller(
                missingId, ownerId, Set.of(RoleName.ROLE_ADMIN)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void updateAccountStatusLocksUpdatesValidatesSystemAndStateTransitions() {
        UUID accountId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        Account wallet = Account.createPersonal(generator.forPersonalWallet(ownerId, "INR"), ownerId, "INR");
        org.springframework.test.util.ReflectionTestUtils.setField(wallet, "id", accountId);

        when(accountRepository.findByIdForUpdate(accountId)).thenReturn(Optional.of(wallet));
        when(accountRepository.saveAndFlush(wallet)).thenReturn(wallet);

        Account frozen = accountService.updateAccountStatus(accountId, adminId, AccountStatus.FROZEN, "Suspicious");
        assertThat(frozen.getStatus()).isEqualTo(AccountStatus.FROZEN);
        verify(accountRepository).findByIdForUpdate(accountId);
        verify(accountRepository).saveAndFlush(wallet);
        verify(auditClient).record(
                eq(adminId), eq("ROLE_ADMIN"), eq("ACCOUNT_STATUS_UPDATED"), eq("ACCOUNT"), eq(accountId), anyMap());

        assertThatThrownBy(() -> accountService.updateAccountStatus(accountId, adminId, AccountStatus.FROZEN, null))
                .isInstanceOf(InvalidStateTransitionException.class);

        UUID systemId = UUID.randomUUID();
        Account system = new Account(
                "SYS-CLEARING-INR", null, null, AccountType.SYSTEM_CLEARING, "INR",
                BigDecimal.ZERO, AccountStatus.ACTIVE);
        when(accountRepository.findByIdForUpdate(systemId)).thenReturn(Optional.of(system));
        assertThatThrownBy(() -> accountService.updateAccountStatus(systemId, adminId, AccountStatus.FROZEN, null))
                .isInstanceOf(BusinessRuleException.class);

        UUID missingId = UUID.randomUUID();
        when(accountRepository.findByIdForUpdate(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> accountService.updateAccountStatus(missingId, adminId, AccountStatus.FROZEN, null))
                .isInstanceOf(ResourceNotFoundException.class);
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

package com.payflow.merchant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.ConflictException;
import com.payflow.merchant.api.dto.MerchantResponse;
import com.payflow.merchant.api.dto.OnboardMerchantRequest;
import com.payflow.merchant.config.MerchantProperties;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantStatus;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.repository.MerchantRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class MerchantServiceTest {

    @Mock
    private MerchantRepository merchantRepository;

    @Mock
    private MerchantWalletClient walletClient;

    @Mock
    private IdentityRoleClient identityRoleClient;

    private MerchantService merchantService;

    @BeforeEach
    void setUp() {
        MerchantProperties props = new MerchantProperties("INR", 150, "pf_test_");
        merchantService = new MerchantService(
                merchantRepository, props, walletClient, identityRoleClient, new NoOpTransactionManager());
    }

    @Test
    void onboardCreatesPendingThenActivatesAfterRemoteCalls() {
        UUID ownerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();

        when(merchantRepository.findByOwnerUserId(ownerId)).thenReturn(Optional.empty());
        Merchant[] stored = new Merchant[1];
        when(merchantRepository.saveAndFlush(any(Merchant.class))).thenAnswer(inv -> {
            Merchant m = inv.getArgument(0);
            if (m.getId() == null) {
                assertThat(m.getStatus()).isEqualTo(MerchantStatus.PENDING);
                ReflectionTestUtils.setField(m, "id", merchantId);
            }
            stored[0] = m;
            return m;
        });
        when(merchantRepository.findById(merchantId)).thenAnswer(inv -> Optional.ofNullable(stored[0]));
        when(walletClient.provisionMerchantWallet(merchantId, ownerId, "INR")).thenReturn(walletId);

        MerchantResponse response = merchantService.onboardMerchant(
                ownerId, new OnboardMerchantRequest("Acme", "RETAIL", "INR"));

        assertThat(response.id()).isEqualTo(merchantId);
        assertThat(response.walletAccountId()).isEqualTo(walletId);
        assertThat(response.status()).isEqualTo(MerchantStatus.ACTIVE);
        verify(identityRoleClient).grantMerchantRole(ownerId);
    }

    @Test
    void handlesActiveUniqueRaceAsConflict() {
        UUID ownerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();

        Merchant activeWinner = new Merchant(ownerId, "Winner", "RETAIL", 150, "INR");
        ReflectionTestUtils.setField(activeWinner, "id", merchantId);
        when(merchantRepository.findByOwnerUserId(ownerId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(activeWinner));
        when(merchantRepository.saveAndFlush(any(Merchant.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key violates uk_merchants_owner_user_id"));

        assertThatThrownBy(() -> merchantService.onboardMerchant(
                ownerId, new OnboardMerchantRequest("Racer", "RETAIL", "INR")))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("MERCHANT_ALREADY_EXISTS");
        verifyNoInteractions(walletClient, identityRoleClient);
    }

    @Test
    void resumesPendingMerchantOnRetryWithSameMerchantId() {
        UUID ownerId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();

        Merchant pending = new Merchant(ownerId, "Retry Co", "RETAIL", 150, "INR");
        pending.markPending();
        ReflectionTestUtils.setField(pending, "id", merchantId);

        when(merchantRepository.findByOwnerUserId(ownerId)).thenReturn(Optional.of(pending));
        when(merchantRepository.findById(merchantId)).thenReturn(Optional.of(pending));
        when(walletClient.provisionMerchantWallet(merchantId, ownerId, "INR")).thenReturn(walletId);
        when(merchantRepository.saveAndFlush(pending)).thenReturn(pending);

        MerchantResponse resumed = merchantService.onboardMerchant(
                ownerId, new OnboardMerchantRequest("Retry Co", "RETAIL", "INR"));
        assertThat(resumed.id()).isEqualTo(merchantId);
        assertThat(resumed.status()).isEqualTo(MerchantStatus.ACTIVE);
        assertThat(resumed.walletAccountId()).isEqualTo(walletId);
    }

    @Test
    void merchantPropertiesRejectsTooLongEnvironmentPrefix() {
        assertThatThrownBy(() -> new MerchantProperties("INR", 150, "pf_too_long_prefix"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("16");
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

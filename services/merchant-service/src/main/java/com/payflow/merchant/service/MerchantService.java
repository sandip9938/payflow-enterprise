package com.payflow.merchant.service;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.merchant.api.dto.MerchantResponse;
import com.payflow.merchant.api.dto.OnboardMerchantRequest;
import com.payflow.merchant.config.MerchantProperties;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.repository.MerchantRepository;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@EnableConfigurationProperties(MerchantProperties.class)
public class MerchantService {

    private static final Logger log = LoggerFactory.getLogger(MerchantService.class);

    private final MerchantRepository merchantRepository;
    private final MerchantProperties merchantProperties;
    private final MerchantWalletClient walletClient;
    private final IdentityRoleClient identityRoleClient;

    public MerchantService(
            MerchantRepository merchantRepository,
            MerchantProperties merchantProperties,
            MerchantWalletClient walletClient,
            IdentityRoleClient identityRoleClient
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository, "merchantRepository must not be null");
        this.merchantProperties = Objects.requireNonNull(merchantProperties, "merchantProperties must not be null");
        this.walletClient = Objects.requireNonNull(walletClient, "walletClient must not be null");
        this.identityRoleClient = Objects.requireNonNull(identityRoleClient, "identityRoleClient must not be null");
    }

    /**
     * Onboards the authenticated user as a merchant, provisions a {@code MERCHANT} wallet in
     * {@code wallet-ledger-service}, and grants {@code ROLE_MERCHANT} in {@code identity-kyc-service}.
     */
    @Transactional
    public MerchantResponse onboardMerchant(UUID ownerUserId, OnboardMerchantRequest request) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        if (merchantRepository.existsByOwnerUserId(ownerUserId)) {
            throw new ConflictException(
                    "MERCHANT_ALREADY_EXISTS",
                    "Merchant Profile Already Exists",
                    "A merchant profile already exists for this user."
            );
        }

        String currency = (request.defaultCurrency() == null || request.defaultCurrency().isBlank())
                ? merchantProperties.defaultCurrency()
                : Merchant.normalizeCurrency(request.defaultCurrency());

        Merchant merchant = new Merchant(
                ownerUserId,
                request.businessName(),
                request.businessCategory(),
                merchantProperties.defaultFeeBps(),
                currency
        );
        Merchant saved = merchantRepository.saveAndFlush(merchant);

        UUID walletAccountId = walletClient.provisionMerchantWallet(saved.getId(), ownerUserId, currency);
        identityRoleClient.grantMerchantRole(ownerUserId);

        saved.attachWalletAccount(walletAccountId);
        Merchant completed = merchantRepository.saveAndFlush(saved);

        log.info("Onboarded merchant [merchantId={}, ownerUserId={}, walletAccountId={}, currency={}]",
                completed.getId(), ownerUserId, walletAccountId, currency);
        return MerchantResponse.from(completed);
    }

    @Transactional(readOnly = true)
    public MerchantResponse getMerchantByOwner(UUID ownerUserId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        return MerchantResponse.from(requireMerchantByOwner(ownerUserId));
    }

    @Transactional(readOnly = true)
    public Merchant requireMerchantByOwner(UUID ownerUserId) {
        return merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));
    }
}

package com.payflow.merchant.service;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.merchant.api.dto.MerchantResponse;
import com.payflow.merchant.api.dto.OnboardMerchantRequest;
import com.payflow.merchant.config.MerchantProperties;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantStatus;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.repository.MerchantRepository;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@EnableConfigurationProperties(MerchantProperties.class)
public class MerchantService {

    private static final String OWNER_UNIQUE_CONSTRAINT = "uk_merchants_owner_user_id";
    private static final Logger log = LoggerFactory.getLogger(MerchantService.class);

    private final MerchantRepository merchantRepository;
    private final MerchantProperties merchantProperties;
    private final MerchantWalletClient walletClient;
    private final IdentityRoleClient identityRoleClient;
    private final TransactionTemplate writeTemplate;
    private final TransactionTemplate readTemplate;

    public MerchantService(
            MerchantRepository merchantRepository,
            MerchantProperties merchantProperties,
            MerchantWalletClient walletClient,
            IdentityRoleClient identityRoleClient,
            PlatformTransactionManager transactionManager
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository, "merchantRepository must not be null");
        this.merchantProperties = Objects.requireNonNull(merchantProperties, "merchantProperties must not be null");
        this.walletClient = Objects.requireNonNull(walletClient, "walletClient must not be null");
        this.identityRoleClient = Objects.requireNonNull(identityRoleClient, "identityRoleClient must not be null");
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");

        this.writeTemplate = new TransactionTemplate(transactionManager);
        this.writeTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.readTemplate = new TransactionTemplate(transactionManager);
        this.readTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTemplate.setReadOnly(true);
    }

    /**
     * Onboards the authenticated user as a merchant without holding a database transaction open
     * across remote HTTP calls. A {@code PENDING} row is persisted first so retries after a
     * transient downstream failure reuse the exact same {@code merchantId} instead of leaving
     * orphaned wallets.
     */
    public MerchantResponse onboardMerchant(UUID ownerUserId, OnboardMerchantRequest request) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        Merchant pending = createOrResumePending(ownerUserId, request);

        // Execute S2S calls strictly outside any DB transaction.
        UUID walletAccountId = walletClient.provisionMerchantWallet(
                pending.getId(), ownerUserId, pending.getDefaultCurrency());
        identityRoleClient.grantMerchantRole(ownerUserId);

        Merchant completed = Objects.requireNonNull(writeTemplate.execute(status -> {
            Merchant merchant = merchantRepository.findById(pending.getId()).orElseThrow();
            merchant.attachWalletAccount(walletAccountId);
            merchant.activate();
            return merchantRepository.saveAndFlush(merchant);
        }));

        log.info("Onboarded merchant [merchantId={}, ownerUserId={}, walletAccountId={}, currency={}]",
                completed.getId(), ownerUserId, walletAccountId, completed.getDefaultCurrency());
        return MerchantResponse.from(completed);
    }

    private Merchant createOrResumePending(UUID ownerUserId, OnboardMerchantRequest request) {
        try {
            return Objects.requireNonNull(writeTemplate.execute(status -> {
                Optional<Merchant> existing = merchantRepository.findByOwnerUserId(ownerUserId);
                if (existing.isPresent()) {
                    return resumePendingOrRejectDuplicate(existing.get());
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
                merchant.markPending();
                return merchantRepository.saveAndFlush(merchant);
            }));
        } catch (DataIntegrityViolationException ex) {
            if (!isOwnerUniqueViolation(ex)) {
                throw ex;
            }
            Merchant winner = Objects.requireNonNull(
                            readTemplate.execute(status -> merchantRepository.findByOwnerUserId(ownerUserId)))
                    .orElseThrow(() -> ex);
            return resumePendingOrRejectDuplicate(winner);
        }
    }

    private static Merchant resumePendingOrRejectDuplicate(Merchant existing) {
        if (existing.getStatus() == MerchantStatus.PENDING) {
            return existing;
        }
        throw new ConflictException(
                "MERCHANT_ALREADY_EXISTS",
                "Merchant Profile Already Exists",
                "A merchant profile already exists for this user."
        );
    }

    private static boolean isOwnerUniqueViolation(DataIntegrityViolationException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(OWNER_UNIQUE_CONSTRAINT)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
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

package com.payflow.merchant.service;

import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.util.HashUtils;
import com.payflow.merchant.api.dto.ApiKeyIssuedResponse;
import com.payflow.merchant.api.dto.ApiKeySummaryResponse;
import com.payflow.merchant.api.dto.IssueApiKeyRequest;
import com.payflow.merchant.config.MerchantProperties;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantApiKey;
import com.payflow.merchant.domain.MerchantStatus;
import com.payflow.merchant.integration.MerchantAuditClient;
import com.payflow.merchant.repository.MerchantApiKeyRepository;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.security.MerchantApiKeyPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Issues, revokes, lists, and authenticates SHA-256 hashed merchant S2S API keys.
 * Key format: {@code <envPrefix><8-hex-prefix>_<32-hex-secret>} (default {@code pf_test_...}).
 * Only the prefix and SHA-256 digest are stored in PostgreSQL; plaintext is returned once.
 */
@Service
public class MerchantApiKeyService {

    private static final int PREFIX_RANDOM_BYTES = 4;
    private static final int SECRET_RANDOM_BYTES = 16;
    private static final Duration LAST_USED_UPDATE_INTERVAL = Duration.ofSeconds(60);
    private static final HexFormat HEX = HexFormat.of();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final Logger log = LoggerFactory.getLogger(MerchantApiKeyService.class);

    private final MerchantRepository merchantRepository;
    private final MerchantApiKeyRepository apiKeyRepository;
    private final MerchantProperties merchantProperties;
    private final MerchantAuditClient auditClient;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public MerchantApiKeyService(
            MerchantRepository merchantRepository,
            MerchantApiKeyRepository apiKeyRepository,
            MerchantProperties merchantProperties,
            MerchantAuditClient auditClient,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository, "merchantRepository must not be null");
        this.apiKeyRepository = Objects.requireNonNull(apiKeyRepository, "apiKeyRepository must not be null");
        this.merchantProperties = Objects.requireNonNull(merchantProperties, "merchantProperties must not be null");
        this.auditClient = Objects.requireNonNull(auditClient, "auditClient must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    @Transactional
    public ApiKeyIssuedResponse issueKey(UUID ownerUserId, IssueApiKeyRequest request) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));

        byte[] prefixBytes = new byte[PREFIX_RANDOM_BYTES];
        byte[] secretBytes = new byte[SECRET_RANDOM_BYTES];
        SECURE_RANDOM.nextBytes(prefixBytes);
        SECURE_RANDOM.nextBytes(secretBytes);

        String keyPrefix = merchantProperties.apiKeyEnvironmentPrefix() + HEX.formatHex(prefixBytes);
        String rawApiKey = keyPrefix + "_" + HEX.formatHex(secretBytes);
        String keyHash = HashUtils.sha256Hex(rawApiKey);

        MerchantApiKey apiKey = new MerchantApiKey(
                merchant.getId(), keyPrefix, keyHash, request.label(), request.expiresAt());
        MerchantApiKey saved = apiKeyRepository.saveAndFlush(apiKey);

        log.info("Issued merchant API key [keyId={}, merchantId={}, keyPrefix={}]",
                saved.getId(), merchant.getId(), saved.getKeyPrefix());

        return new ApiKeyIssuedResponse(
                saved.getId(),
                saved.getKeyPrefix(),
                rawApiKey,
                saved.getLabel(),
                saved.getStatus(),
                saved.getExpiresAt(),
                saved.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<ApiKeySummaryResponse> listKeys(UUID ownerUserId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));
        return apiKeyRepository.findAllByMerchantIdOrderByCreatedAtDescIdDesc(merchant.getId()).stream()
                .map(ApiKeySummaryResponse::from)
                .toList();
    }

    public void revokeKey(UUID ownerUserId, UUID keyId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(keyId, "keyId must not be null");

        RevokedKeyInfo revoked = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "MERCHANT_NOT_FOUND",
                            "No merchant profile found for the current user."
                    ));
            MerchantApiKey key = apiKeyRepository.findByIdAndMerchantId(keyId, merchant.getId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "API_KEY_NOT_FOUND",
                            "API key " + keyId + " was not found."
                    ));
            key.revoke();
            apiKeyRepository.saveAndFlush(key);
            return new RevokedKeyInfo(merchant.getId(), key.getId(), key.getKeyPrefix());
        }));

        // Forward audit event strictly outside the DB transaction so no connection is held across HTTP I/O.
        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("merchantId", revoked.merchantId().toString());
        auditMetadata.put("keyPrefix", revoked.keyPrefix());
        auditClient.record(
                ownerUserId,
                "ROLE_MERCHANT",
                "API_KEY_REVOKED",
                "MERCHANT_API_KEY",
                revoked.keyId(),
                auditMetadata
        );
        log.info("Revoked merchant API key [keyId={}, merchantId={}, keyPrefix={}]",
                revoked.keyId(), revoked.merchantId(), revoked.keyPrefix());
    }

    private record RevokedKeyInfo(UUID merchantId, UUID keyId, String keyPrefix) {
    }

    @Transactional
    public MerchantApiKeyPrincipal authenticate(String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank()) {
            throw unauthorized("API key is missing.");
        }
        String trimmed = rawApiKey.trim();
        if (!trimmed.startsWith(merchantProperties.apiKeyEnvironmentPrefix())) {
            throw unauthorized("Invalid API key.");
        }
        String presentedHash = HashUtils.sha256Hex(trimmed);
        MerchantApiKey stored = apiKeyRepository.findByKeyHash(presentedHash)
                .orElseThrow(() -> unauthorized("Invalid API key."));

        if (!MessageDigest.isEqual(
                stored.getKeyHash().getBytes(StandardCharsets.UTF_8),
                presentedHash.getBytes(StandardCharsets.UTF_8))) {
            throw unauthorized("Invalid API key.");
        }

        Instant now = Instant.now(clock);
        if (!stored.isUsable(now)) {
            throw unauthorized("API key is revoked or expired.");
        }

        Merchant merchant = merchantRepository.findById(stored.getMerchantId())
                .orElseThrow(() -> unauthorized("Merchant account not found."));
        if (merchant.getStatus() != MerchantStatus.ACTIVE) {
            throw unauthorized("Merchant account is not active.");
        }

        if (stored.getLastUsedAt() == null
                || stored.getLastUsedAt().isBefore(now.minus(LAST_USED_UPDATE_INTERVAL))) {
            stored.markUsed(now);
            apiKeyRepository.saveAndFlush(stored);
        }

        return new MerchantApiKeyPrincipal(
                merchant.getId(), stored.getId(), merchant.getOwnerUserId(), stored.getKeyPrefix());
    }

    private static PayFlowException unauthorized(String detail) {
        return new PayFlowException(
                HttpStatus.UNAUTHORIZED,
                "INVALID_API_KEY",
                "Unauthorized",
                detail
        ) {
        };
    }
}

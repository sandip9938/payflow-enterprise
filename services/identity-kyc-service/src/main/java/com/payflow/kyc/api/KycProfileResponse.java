package com.payflow.kyc.api;

import com.payflow.kyc.config.KycLimitProperties.TierLimit;
import com.payflow.kyc.domain.KycDocumentType;
import com.payflow.kyc.domain.KycProfile;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Safe KYC status and effective tier limits view returned by {@code /api/v1/kyc/**}.
 * Only {@code documentType} and {@code documentLast4} are ever exposed.
 */
public record KycProfileResponse(
        UUID id,
        UUID userId,
        KycTier tier,
        KycStatus status,
        KycDocumentType documentType,
        String documentLast4,
        Instant verifiedAt,
        String rejectionReason,
        Instant createdAt,
        Instant updatedAt,
        KycLimitsResponse limits
) {

    public static KycProfileResponse from(KycProfile profile, TierLimit tierLimit) {
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(tierLimit, "tierLimit must not be null");
        return new KycProfileResponse(
                profile.getId(),
                profile.getUser().getId(),
                profile.getTier(),
                profile.getStatus(),
                profile.getDocumentType(),
                profile.getDocumentLast4(),
                profile.getVerifiedAt(),
                profile.getRejectionReason(),
                profile.getCreatedAt(),
                profile.getUpdatedAt(),
                KycLimitsResponse.from(tierLimit)
        );
    }

    public static KycProfileResponse unverified(UUID userId, TierLimit tier0Limit) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(tier0Limit, "tier0Limit must not be null");
        return new KycProfileResponse(
                null,
                userId,
                KycTier.TIER_0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                KycLimitsResponse.from(tier0Limit)
        );
    }
}

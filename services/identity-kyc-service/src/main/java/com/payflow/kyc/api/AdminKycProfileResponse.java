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
 * Administrative KYC profile view returned by {@code /api/v1/admin/kyc/**}, including verifier
 * identity for compliance auditability. Only {@code documentType} and {@code documentLast4} are
 * ever exposed.
 */
public record AdminKycProfileResponse(
        UUID id,
        UUID userId,
        KycTier tier,
        KycStatus status,
        KycDocumentType documentType,
        String documentLast4,
        UUID verifiedBy,
        Instant verifiedAt,
        String rejectionReason,
        Instant createdAt,
        Instant updatedAt,
        KycLimitsResponse limits
) {

    public static AdminKycProfileResponse from(KycProfile profile, TierLimit tierLimit) {
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(tierLimit, "tierLimit must not be null");
        UUID verifierId = profile.getVerifiedBy() != null ? profile.getVerifiedBy().getId() : null;
        return new AdminKycProfileResponse(
                profile.getId(),
                profile.getUser().getId(),
                profile.getTier(),
                profile.getStatus(),
                profile.getDocumentType(),
                profile.getDocumentLast4(),
                verifierId,
                profile.getVerifiedAt(),
                profile.getRejectionReason(),
                profile.getCreatedAt(),
                profile.getUpdatedAt(),
                KycLimitsResponse.from(tierLimit)
        );
    }
}

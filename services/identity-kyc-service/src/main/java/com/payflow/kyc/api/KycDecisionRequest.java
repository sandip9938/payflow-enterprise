package com.payflow.kyc.api;

import com.payflow.kyc.domain.KycProfile;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request payload for an administrator approving or rejecting a pending KYC submission.
 */
@ValidKycDecision
public record KycDecisionRequest(
        @NotNull(message = "Decision is required")
        KycStatus decision,

        KycTier tier,

        @Size(max = KycProfile.MAX_REJECTION_REASON_LENGTH,
                message = "Rejection reason must not exceed 500 characters")
        String rejectionReason
) {

    @Override
    public String toString() {
        return "KycDecisionRequest[decision=" + decision + ", tier=" + tier + "]";
    }
}

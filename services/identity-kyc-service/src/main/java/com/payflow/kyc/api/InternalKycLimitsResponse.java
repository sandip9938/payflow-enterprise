package com.payflow.kyc.api;

import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.domain.KycTier;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Internal service-to-service response exposing a user's effective KYC tier and monetary limits.
 */
public record InternalKycLimitsResponse(
        UUID userId,
        KycTier tier,
        KycStatus status,
        BigDecimal maxSingleTransaction,
        BigDecimal maxDailyTransfer,
        BigDecimal maxSingleDeposit
) {

    public static InternalKycLimitsResponse from(KycProfileResponse profile) {
        return new InternalKycLimitsResponse(
                profile.userId(),
                profile.tier(),
                profile.status(),
                profile.limits().maxSingleTransaction(),
                profile.limits().maxDailyTransfer(),
                profile.limits().maxSingleDeposit()
        );
    }
}

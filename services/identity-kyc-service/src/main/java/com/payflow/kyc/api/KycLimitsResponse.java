package com.payflow.kyc.api;

import com.payflow.kyc.config.KycLimitProperties.TierLimit;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Effective monetary limits associated with a user's current KYC tier.
 */
public record KycLimitsResponse(
        BigDecimal maxSingleTransaction,
        BigDecimal maxDailyTransfer,
        BigDecimal maxSingleDeposit
) {

    public static KycLimitsResponse from(TierLimit limit) {
        Objects.requireNonNull(limit, "limit must not be null");
        return new KycLimitsResponse(
                limit.maxSingleTransaction(),
                limit.maxDailyTransfer(),
                limit.maxSingleDeposit()
        );
    }
}

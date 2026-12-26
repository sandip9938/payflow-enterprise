package com.payflow.kyc.config;

import com.payflow.common.util.MoneyUtils;
import com.payflow.kyc.domain.KycTier;
import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Strongly typed KYC tier transaction and deposit limits bound from {@code payflow.kyc.limits.*}.
 */
@ConfigurationProperties(prefix = "payflow.kyc.limits")
public record KycLimitProperties(
        TierLimit tier0,
        TierLimit tier1,
        TierLimit tier2
) {

    public KycLimitProperties {
        Objects.requireNonNull(tier0, "payflow.kyc.limits.tier0 must not be null");
        Objects.requireNonNull(tier1, "payflow.kyc.limits.tier1 must not be null");
        Objects.requireNonNull(tier2, "payflow.kyc.limits.tier2 must not be null");
        requireNonDecreasing(tier0, tier1, "tier0", "tier1");
        requireNonDecreasing(tier1, tier2, "tier1", "tier2");
    }

    public TierLimit forTier(KycTier tier) {
        Objects.requireNonNull(tier, "tier must not be null");
        return switch (tier) {
            case TIER_0 -> tier0;
            case TIER_1 -> tier1;
            case TIER_2 -> tier2;
        };
    }

    private static void requireNonDecreasing(TierLimit lower, TierLimit higher, String lowerName, String higherName) {
        if (lower.maxSingleTransaction().compareTo(higher.maxSingleTransaction()) > 0) {
            throw new IllegalArgumentException(
                    higherName + ".maxSingleTransaction must be >= " + lowerName + ".maxSingleTransaction");
        }
        if (lower.maxDailyTransfer().compareTo(higher.maxDailyTransfer()) > 0) {
            throw new IllegalArgumentException(
                    higherName + ".maxDailyTransfer must be >= " + lowerName + ".maxDailyTransfer");
        }
        if (lower.maxSingleDeposit().compareTo(higher.maxSingleDeposit()) > 0) {
            throw new IllegalArgumentException(
                    higherName + ".maxSingleDeposit must be >= " + lowerName + ".maxSingleDeposit");
        }
    }

    /**
     * Monetary caps applicable to a single {@link KycTier}, normalized to {@code NUMERIC(19, 4)}.
     */
    public record TierLimit(
            BigDecimal maxSingleTransaction,
            BigDecimal maxDailyTransfer,
            BigDecimal maxSingleDeposit
    ) {

        public TierLimit {
            maxSingleTransaction = MoneyUtils.requirePositive(maxSingleTransaction, "maxSingleTransaction");
            maxDailyTransfer = MoneyUtils.requirePositive(maxDailyTransfer, "maxDailyTransfer");
            maxSingleDeposit = MoneyUtils.requirePositive(maxSingleDeposit, "maxSingleDeposit");
            if (maxDailyTransfer.compareTo(maxSingleTransaction) < 0) {
                throw new IllegalArgumentException("maxDailyTransfer must be >= maxSingleTransaction");
            }
        }
    }
}

package com.payflow.payment.integration;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Port for fetching effective KYC tier limits from {@code identity-kyc-service}.
 */
public interface KycLimitsClient {

    KycLimitsSnapshot getLimits(UUID userId);

    record KycLimitsSnapshot(
            UUID userId,
            String tier,
            String status,
            BigDecimal maxSingleTransaction,
            BigDecimal maxDailyTransfer,
            BigDecimal maxSingleDeposit
    ) {
    }
}

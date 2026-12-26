package com.payflow.kyc.domain;

/**
 * Compliance verification tier controlling transaction and deposit limits.
 * New and unverified users default to {@link #TIER_0}.
 */
public enum KycTier {
    TIER_0,
    TIER_1,
    TIER_2
}

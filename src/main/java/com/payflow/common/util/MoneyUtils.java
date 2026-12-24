package com.payflow.common.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Validation and normalization helpers for exact decimal monetary values matching PostgreSQL {@code NUMERIC(19, 4)}.
 */
public final class MoneyUtils {

    public static final int SCALE = 4;
    public static final int MAX_PRECISION = 19;
    public static final int MAX_INTEGER_DIGITS = MAX_PRECISION - SCALE;

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE, RoundingMode.UNNECESSARY);

    private MoneyUtils() {
    }

    /**
     * Returns {@code true} if {@code amount} is non-null and has at most {@value #SCALE} fractional digits.
     */
    public static boolean hasValidScale(BigDecimal amount) {
        return amount != null && amount.scale() <= SCALE;
    }

    /**
     * Validates that {@code amount} is non-null, has scale at most {@value #SCALE}, and fits within
     * {@code NUMERIC(19, 4)}, returning it normalized to exactly {@value #SCALE} decimal places.
     */
    public static BigDecimal normalize(BigDecimal amount) {
        return normalize(amount, "amount");
    }

    /**
     * Validates that {@code amount} is non-null, has scale at most {@value #SCALE}, and fits within
     * {@code NUMERIC(19, 4)}, returning it normalized to exactly {@value #SCALE} decimal places.
     */
    public static BigDecimal normalize(BigDecimal amount, String fieldName) {
        String label = (fieldName == null || fieldName.isBlank()) ? "amount" : fieldName;
        if (amount == null) {
            throw new IllegalArgumentException(label + " must not be null");
        }
        if (amount.scale() > SCALE) {
            throw new IllegalArgumentException(
                    label + " scale must not exceed " + SCALE + " decimal places (got " + amount.scale() + ")");
        }
        if (amount.signum() == 0) {
            return ZERO;
        }
        long integerDigits = (long) amount.precision() - amount.scale();
        if (integerDigits > MAX_INTEGER_DIGITS) {
            throw new IllegalArgumentException(
                    label + " exceeds maximum precision of NUMERIC(" + MAX_PRECISION + ", " + SCALE + ")");
        }
        return amount.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    /**
     * Validates that {@code amount} is strictly positive and conforms to {@code NUMERIC(19, 4)}.
     */
    public static BigDecimal requirePositive(BigDecimal amount) {
        return requirePositive(amount, "amount");
    }

    /**
     * Validates that {@code amount} is strictly positive and conforms to {@code NUMERIC(19, 4)}.
     */
    public static BigDecimal requirePositive(BigDecimal amount, String fieldName) {
        BigDecimal normalized = normalize(amount, fieldName);
        String label = (fieldName == null || fieldName.isBlank()) ? "amount" : fieldName;
        if (normalized.signum() <= 0) {
            throw new IllegalArgumentException(label + " must be greater than zero");
        }
        return normalized;
    }

    /**
     * Validates that {@code amount} is zero or positive and conforms to {@code NUMERIC(19, 4)}.
     */
    public static BigDecimal requireNonNegative(BigDecimal amount) {
        return requireNonNegative(amount, "amount");
    }

    /**
     * Validates that {@code amount} is zero or positive and conforms to {@code NUMERIC(19, 4)}.
     */
    public static BigDecimal requireNonNegative(BigDecimal amount, String fieldName) {
        BigDecimal normalized = normalize(amount, fieldName);
        String label = (fieldName == null || fieldName.isBlank()) ? "amount" : fieldName;
        if (normalized.signum() < 0) {
            throw new IllegalArgumentException(label + " must not be negative");
        }
        return normalized;
    }
}

package com.payflow.payment.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Request payload for full or partial refunds ({@code POST /api/v1/payments/{paymentId}/refunds}).
 */
public record RefundRequest(
        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than zero")
        @Digits(integer = 15, fraction = 2, message = "amount must have at most 2 decimal places")
        BigDecimal amount,

        @Size(max = MAX_REASON_LENGTH, message = "reason must not exceed 500 characters")
        String reason
) {

    public static final int MAX_REASON_LENGTH = 500;

    @Override
    public String toString() {
        return "RefundRequest[hasReason=" + (reason != null && !reason.isBlank()) + "]";
    }
}

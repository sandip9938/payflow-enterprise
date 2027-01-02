package com.payflow.payment.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Request payload for simulated wallet top-up deposits ({@code POST /api/v1/payments/deposits}).
 */
public record DepositRequest(
        @NotNull(message = "Account ID is required")
        UUID accountId,

        @NotNull(message = "Amount is required")
        @DecimalMin(value = "0.01", message = "Amount must be greater than zero")
        @Digits(integer = 15, fraction = 2, message = "Amount must have at most 2 decimal places")
        BigDecimal amount,

        @NotBlank(message = "Currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be a 3-letter uppercase ISO code")
        String currency,

        @Size(max = MAX_DESCRIPTION_LENGTH, message = "Description must not exceed 500 characters")
        String description
) {

    public static final int MAX_DESCRIPTION_LENGTH = 500;

    @Override
    public String toString() {
        return "DepositRequest[accountId=" + accountId
                + ", amount=" + amount
                + ", currency=" + currency + "]";
    }
}

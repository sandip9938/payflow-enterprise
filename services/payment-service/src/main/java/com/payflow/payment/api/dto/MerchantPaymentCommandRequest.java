package com.payflow.payment.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Internal S2S command payload sent from {@code merchant-service} to execute a merchant checkout
 * payment with exact basis-point fee routing.
 */
public record MerchantPaymentCommandRequest(
        @NotNull(message = "merchantId is required")
        UUID merchantId,

        @NotNull(message = "merchantOwnerUserId is required")
        UUID merchantOwnerUserId,

        @NotNull(message = "merchantWalletAccountId is required")
        UUID merchantWalletAccountId,

        @Min(value = 0, message = "feeBps must be between 0 and 10000")
        @Max(value = 10_000, message = "feeBps must be between 0 and 10000")
        int feeBps,

        @NotNull(message = "customerAccountId is required")
        UUID customerAccountId,

        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than zero")
        @Digits(integer = 15, fraction = 2, message = "amount must have at most 2 decimal places")
        BigDecimal amount,

        @NotBlank(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
        String currency,

        @Size(max = MAX_DESCRIPTION_LENGTH, message = "description must not exceed 500 characters")
        String description
) {

    public static final int MAX_DESCRIPTION_LENGTH = 500;

    @Override
    public String toString() {
        return "MerchantPaymentCommandRequest[merchantId=" + merchantId
                + ", customerAccountId=" + customerAccountId
                + ", feeBps=" + feeBps
                + ", currency=" + currency + "]";
    }
}

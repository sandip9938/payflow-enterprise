package com.payflow.merchant.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public record MerchantCheckoutRequest(
        @NotNull(message = "customerAccountId is required")
        UUID customerAccountId,

        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than zero")
        @Digits(integer = 15, fraction = 2, message = "amount must have at most 2 decimal places")
        BigDecimal amount,

        @NotBlank(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
        String currency,

        @Size(max = 500, message = "description must not exceed 500 characters")
        String description
) {

    @Override
    public String toString() {
        return "MerchantCheckoutRequest[customerAccountId=" + customerAccountId
                + ", currency=" + currency + "]";
    }
}

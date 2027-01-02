package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.SettlementPayout;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record SettlementRequest(
        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be greater than zero")
        @Digits(integer = 15, fraction = 2, message = "amount must have at most 2 decimal places")
        BigDecimal amount,

        @NotBlank(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
        String currency,

        @Size(max = SettlementPayout.MAX_BANK_REFERENCE_LENGTH, message = "bankReference must not exceed 128 characters")
        String bankReference
) {

    @Override
    public String toString() {
        return "SettlementRequest[currency=" + currency + ", hasBankRef="
                + (bankReference != null && !bankReference.isBlank()) + "]";
    }
}

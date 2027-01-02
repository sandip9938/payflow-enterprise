package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.Merchant;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record OnboardMerchantRequest(
        @NotBlank(message = "businessName is required")
        @Size(max = Merchant.MAX_BUSINESS_NAME_LENGTH, message = "businessName must not exceed 150 characters")
        String businessName,

        @NotBlank(message = "businessCategory is required")
        @Size(max = Merchant.MAX_BUSINESS_CATEGORY_LENGTH, message = "businessCategory must not exceed 80 characters")
        String businessCategory,

        @Pattern(regexp = "^[A-Z]{3}$", message = "defaultCurrency must be a 3-letter uppercase ISO code")
        String defaultCurrency
) {
}

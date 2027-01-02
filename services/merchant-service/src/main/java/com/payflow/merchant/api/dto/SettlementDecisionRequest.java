package com.payflow.merchant.api.dto;

import com.payflow.merchant.domain.SettlementPayout;
import com.payflow.merchant.domain.SettlementStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SettlementDecisionRequest(
        @NotNull(message = "decision is required")
        SettlementStatus decision,

        @Size(max = SettlementPayout.MAX_BANK_REFERENCE_LENGTH, message = "bankReference must not exceed 128 characters")
        String bankReference
) {
}

package com.payflow.ledger.api;

import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Internal S2S request payload to post a balanced double-entry journal transaction.
 */
public record InternalLedgerPostingRequest(
        @NotBlank(message = "referenceCode is required")
        @Size(max = 64, message = "referenceCode must not exceed 64 characters")
        String referenceCode,

        @NotNull(message = "txType is required")
        JournalTxType txType,

        @NotBlank(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
        String currency,

        @Size(max = 500, message = "description must not exceed 500 characters")
        String description,

        UUID originalJournalId,
        UUID createdBy,

        @NotEmpty(message = "legs must not be empty")
        @Valid
        List<Leg> legs
) {

    public record Leg(
            @NotNull(message = "accountId is required")
            UUID accountId,

            @NotNull(message = "direction is required")
            LedgerDirection direction,

            @NotNull(message = "amount is required")
            @DecimalMin(value = "0.0001", message = "amount must be positive")
            @Digits(integer = 15, fraction = 4, message = "amount must fit within NUMERIC(19, 4)")
            BigDecimal amount
    ) {
    }
}

package com.payflow.account.api;

import com.payflow.account.domain.AccountStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request payload for an administrator updating a wallet account's status
 * ({@code ACTIVE}, {@code FROZEN}, or {@code CLOSED}).
 */
public record UpdateAccountStatusRequest(
        @NotNull(message = "Status is required")
        AccountStatus status,

        @Size(max = MAX_REASON_LENGTH, message = "Reason must not exceed 500 characters")
        String reason
) {

    public static final int MAX_REASON_LENGTH = 500;

    @Override
    public String toString() {
        return "UpdateAccountStatusRequest[status=" + status + "]";
    }
}

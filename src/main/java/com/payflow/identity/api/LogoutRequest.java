package com.payflow.identity.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload for revoking the caller's refresh token family on logout.
 * Raw refresh token values are intentionally redacted from {@link #toString()}.
 */
public record LogoutRequest(
        @NotBlank(message = "Refresh token is required")
        @Size(max = 512, message = "Refresh token must not exceed 512 characters")
        String refreshToken
) {

    @Override
    public String toString() {
        return "LogoutRequest[refreshToken=***REDACTED***]";
    }
}

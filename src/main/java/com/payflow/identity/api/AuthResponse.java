package com.payflow.identity.api;

import java.time.Instant;

/**
 * Authentication response containing a short-lived bearer access JWT, a rotating opaque
 * refresh token, expiry metadata, and the authenticated user's profile.
 * Token values are intentionally redacted from {@link #toString()}.
 */
public record AuthResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        Instant refreshTokenExpiresAt,
        UserProfileResponse user
) {

    public static final String TOKEN_TYPE_BEARER = "Bearer";

    @Override
    public String toString() {
        return "AuthResponse[accessToken=***REDACTED***"
                + ", refreshToken=***REDACTED***"
                + ", tokenType=" + tokenType
                + ", expiresIn=" + expiresIn
                + ", refreshTokenExpiresAt=" + refreshTokenExpiresAt
                + ", user=" + user + "]";
    }
}

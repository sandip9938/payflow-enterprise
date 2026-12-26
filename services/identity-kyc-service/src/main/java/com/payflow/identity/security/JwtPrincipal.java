package com.payflow.identity.security;

import com.payflow.identity.domain.RoleName;
import java.security.Principal;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Authenticated principal extracted from a validated PayFlow access JWT.
 * Never holds the raw bearer token string.
 */
public record JwtPrincipal(
        UUID userId,
        Set<RoleName> roles,
        String tokenId,
        Instant issuedAt,
        Instant expiresAt
) implements Principal {

    public JwtPrincipal {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(roles, "roles must not be null");
        roles = Set.copyOf(roles);
        if (tokenId == null || tokenId.isBlank()) {
            throw new IllegalArgumentException("tokenId must not be blank");
        }
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    @Override
    public String getName() {
        return userId.toString();
    }
}

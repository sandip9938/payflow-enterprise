package com.payflow.merchant.security;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public record JwtPrincipal(UUID userId, Set<RoleName> roles, String tokenId, Instant expiresAt) {

    public JwtPrincipal {
        Objects.requireNonNull(userId, "userId must not be null");
        roles = Set.copyOf(Objects.requireNonNull(roles, "roles must not be null"));
        if (tokenId == null || tokenId.isBlank()) {
            throw new IllegalArgumentException("tokenId must not be blank");
        }
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }
}

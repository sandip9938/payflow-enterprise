package com.payflow.identity.api;

import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.User;
import com.payflow.identity.domain.UserStatus;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Safe authenticated user profile view returned by auth endpoints.
 * Password hashes are never exposed.
 */
public record UserProfileResponse(
        UUID id,
        String email,
        String fullName,
        UserStatus status,
        Set<RoleName> roles,
        Instant createdAt
) {

    public UserProfileResponse {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public static UserProfileResponse from(User user) {
        Objects.requireNonNull(user, "user must not be null");
        Set<RoleName> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(RoleName.class)));
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getStatus(),
                roleNames,
                user.getCreatedAt()
        );
    }
}

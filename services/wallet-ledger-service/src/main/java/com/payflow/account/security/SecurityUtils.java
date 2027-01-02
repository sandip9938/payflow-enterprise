package com.payflow.account.security;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Utility methods for reading the authenticated PayFlow user and roles from {@link SecurityContextHolder}.
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static Optional<JwtPrincipal> findCurrentPrincipal() {
        Authentication authentication = activeAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof JwtPrincipal principal) {
            return Optional.of(principal);
        }
        return Optional.empty();
    }

    public static Optional<UUID> findCurrentUserId() {
        return findCurrentPrincipal().map(JwtPrincipal::userId);
    }

    public static UUID getCurrentUserId() {
        return findCurrentUserId()
                .orElseThrow(() -> new AuthenticationCredentialsNotFoundException(
                        "No authenticated user found in security context."));
    }

    public static Set<RoleName> getCurrentUserRoles() {
        Authentication authentication = activeAuthentication();
        if (authentication == null) {
            return Set.of();
        }
        Set<RoleName> roles = new LinkedHashSet<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String value = authority.getAuthority();
            if (value == null) {
                continue;
            }
            try {
                roles.add(RoleName.valueOf(value));
            } catch (IllegalArgumentException ignored) {
                // Ignore authorities outside the platform RoleName enum.
            }
        }
        return Set.copyOf(roles);
    }

    public static boolean hasRole(RoleName role) {
        Objects.requireNonNull(role, "role must not be null");
        Authentication authentication = activeAuthentication();
        if (authentication == null) {
            return false;
        }
        String expected = role.name();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            if (expected.equals(authority.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private static Authentication activeAuthentication() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return authentication;
    }
}

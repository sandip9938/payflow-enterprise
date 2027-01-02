package com.payflow.payment.security;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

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

    public static UUID getCurrentUserId() {
        return findCurrentPrincipal()
                .map(JwtPrincipal::userId)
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
            try {
                roles.add(RoleName.valueOf(authority.getAuthority()));
            } catch (IllegalArgumentException ignored) {
                // Ignore non-platform authorities.
            }
        }
        return Set.copyOf(roles);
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

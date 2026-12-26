package com.payflow.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.identity.domain.RoleName;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class SecurityUtilsTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void emptyContextReturnsEmptyDefaultsAndThrowsForRequiredUserId() {
        assertThat(SecurityUtils.findCurrentPrincipal()).isEmpty();
        assertThat(SecurityUtils.findCurrentUserId()).isEmpty();
        assertThat(SecurityUtils.getCurrentUserRoles()).isEmpty();
        assertThat(SecurityUtils.hasRole(RoleName.ROLE_USER)).isFalse();
        assertThatThrownBy(SecurityUtils::getCurrentUserId)
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void anonymousAuthenticationIsTreatedAsUnauthenticated() {
        AnonymousAuthenticationToken anonymous = new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        SecurityContextHolder.getContext().setAuthentication(anonymous);

        assertThat(SecurityUtils.findCurrentPrincipal()).isEmpty();
        assertThat(SecurityUtils.findCurrentUserId()).isEmpty();
        assertThat(SecurityUtils.getCurrentUserRoles()).isEmpty();
        assertThat(SecurityUtils.hasRole(RoleName.ROLE_USER)).isFalse();
    }

    @Test
    void extractsUserIdAndRolesFromJwtPrincipalAuthentication() {
        UUID userId = UUID.randomUUID();
        JwtPrincipal principal = new JwtPrincipal(
                userId,
                Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT),
                UUID.randomUUID().toString(),
                Instant.now(),
                Instant.now().plusSeconds(900)
        );
        UsernamePasswordAuthenticationToken auth = UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                List.of(
                        new SimpleGrantedAuthority(RoleName.ROLE_USER.name()),
                        new SimpleGrantedAuthority(RoleName.ROLE_MERCHANT.name()),
                        new SimpleGrantedAuthority("CUSTOM_SCOPE")
                )
        );
        SecurityContextHolder.getContext().setAuthentication(auth);

        assertThat(SecurityUtils.findCurrentPrincipal()).contains(principal);
        assertThat(SecurityUtils.getCurrentUserId()).isEqualTo(userId);
        assertThat(SecurityUtils.getCurrentUserRoles())
                .containsExactlyInAnyOrder(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT);
        assertThat(SecurityUtils.hasRole(RoleName.ROLE_MERCHANT)).isTrue();
        assertThat(SecurityUtils.hasRole(RoleName.ROLE_ADMIN)).isFalse();
    }
}

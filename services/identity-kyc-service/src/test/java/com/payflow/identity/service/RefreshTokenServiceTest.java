package com.payflow.identity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.identity.domain.RefreshToken;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.RefreshTokenRepository;
import com.payflow.identity.repository.UserRepository;
import com.payflow.identity.security.RefreshTokenProperties;
import com.payflow.identity.service.RefreshTokenService.IssuedRefreshToken;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T10:00:00Z");
    private static final Duration REFRESH_TTL = Duration.ofDays(7);

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private UserRepository userRepository;

    private RefreshTokenService refreshTokenService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        RefreshTokenProperties properties = new RefreshTokenProperties(REFRESH_TTL);
        refreshTokenService = new RefreshTokenService(refreshTokenRepository, userRepository, properties, clock);
    }

    @Test
    void issueNewFamilyStoresOnlySha256HexDigestAndRedactsToString() {
        User user = createUser(UUID.randomUUID(), "alice@payflow.dev");
        when(refreshTokenRepository.saveAndFlush(any(RefreshToken.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        IssuedRefreshToken issued = refreshTokenService.issueNewFamily(user);

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).saveAndFlush(captor.capture());
        RefreshToken persisted = captor.getValue();

        assertThat(issued.rawToken()).hasSizeGreaterThanOrEqualTo(43);
        assertThat(issued.expiresAt()).isEqualTo(FIXED_NOW.plus(REFRESH_TTL));
        assertThat(issued.familyId()).isNotNull();
        assertThat(issued.toString()).doesNotContain(issued.rawToken()).contains("***REDACTED***");

        assertThat(persisted.getTokenHash()).isEqualTo(RefreshTokenService.sha256Hex(issued.rawToken()));
        assertThat(persisted.getTokenHash()).matches("^[0-9a-f]{64}$");
        assertThat(persisted.getTokenHash()).isNotEqualTo(issued.rawToken());
        assertThat(persisted.getFamilyId()).isEqualTo(issued.familyId());
        assertThat(persisted.getExpiresAt()).isEqualTo(FIXED_NOW.plus(REFRESH_TTL));
    }

    @Test
    void rotateRevokesOldTokenAndLinksReplacementInSameFamily() {
        UUID userId = UUID.randomUUID();
        User user = createUser(userId, "alice@payflow.dev");
        user.addRole(new Role(RoleName.ROLE_USER));
        UUID familyId = UUID.randomUUID();
        String rawOld = "old-opaque-refresh-token";
        String oldHash = RefreshTokenService.sha256Hex(rawOld);

        RefreshToken existing = new RefreshToken(user, familyId, oldHash, FIXED_NOW.plus(Duration.ofDays(1)));
        ReflectionTestUtils.setField(existing, "id", UUID.randomUUID());

        when(refreshTokenRepository.findFamilyIdByTokenHash(oldHash)).thenReturn(Optional.of(familyId));
        when(refreshTokenRepository.findByTokenHashForUpdate(oldHash)).thenReturn(Optional.of(existing));
        when(userRepository.findWithRolesById(userId)).thenReturn(Optional.of(user));
        when(refreshTokenRepository.saveAndFlush(any(RefreshToken.class))).thenAnswer(invocation -> {
            RefreshToken rt = invocation.getArgument(0);
            if (rt.getId() == null) {
                ReflectionTestUtils.setField(rt, "id", UUID.randomUUID());
            }
            return rt;
        });

        IssuedRefreshToken rotated = refreshTokenService.rotate(rawOld);

        InOrder order = inOrder(refreshTokenRepository);
        order.verify(refreshTokenRepository).findFamilyIdByTokenHash(oldHash);
        order.verify(refreshTokenRepository).lockFamily(familyId);
        order.verify(refreshTokenRepository).findByTokenHashForUpdate(oldHash);

        assertThat(rotated.rawToken()).isNotEqualTo(rawOld);
        assertThat(rotated.familyId()).isEqualTo(familyId);
        assertThat(rotated.expiresAt()).isEqualTo(FIXED_NOW.plus(REFRESH_TTL));
        assertThat(existing.isRevoked()).isTrue();
        assertThat(existing.getRevokedAt()).isEqualTo(FIXED_NOW);
        assertThat(existing.getReplacedBy()).isNotNull();
        assertThat(existing.getReplacedBy().getTokenHash())
                .isEqualTo(RefreshTokenService.sha256Hex(rotated.rawToken()));
        assertThat(existing.getReplacedBy().getFamilyId()).isEqualTo(familyId);
    }

    @Test
    void rotateDetectsReplayOfRevokedTokenAndRevokesEntireFamily() {
        UUID userId = UUID.randomUUID();
        User user = createUser(userId, "bob@payflow.dev");
        UUID familyId = UUID.randomUUID();
        String rawRevoked = "replayed-refresh-token";
        String revokedHash = RefreshTokenService.sha256Hex(rawRevoked);

        RefreshToken revoked = new RefreshToken(user, familyId, revokedHash, FIXED_NOW.plus(Duration.ofDays(1)));
        revoked.revoke(FIXED_NOW.minus(Duration.ofMinutes(5)));

        when(refreshTokenRepository.findFamilyIdByTokenHash(revokedHash)).thenReturn(Optional.of(familyId));
        when(refreshTokenRepository.findByTokenHashForUpdate(revokedHash)).thenReturn(Optional.of(revoked));
        when(refreshTokenRepository.revokeAllActiveByFamilyId(familyId, FIXED_NOW)).thenReturn(1);

        assertThatThrownBy(() -> refreshTokenService.rotate(rawRevoked))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_REFRESH_TOKEN_REUSED))
                .hasMessageNotContaining(rawRevoked);

        InOrder order = inOrder(refreshTokenRepository);
        order.verify(refreshTokenRepository).findFamilyIdByTokenHash(revokedHash);
        order.verify(refreshTokenRepository).lockFamily(familyId);
        order.verify(refreshTokenRepository).findByTokenHashForUpdate(revokedHash);
        order.verify(refreshTokenRepository).revokeAllActiveByFamilyId(familyId, FIXED_NOW);
        verify(refreshTokenRepository, never()).saveAndFlush(any());
    }

    @Test
    void rotateRejectsExpiredTokenWithoutRevokingOrMutatingFamily() {
        User user = createUser(UUID.randomUUID(), "carol@payflow.dev");
        UUID familyId = UUID.randomUUID();
        String rawExpired = "expired-refresh-token";
        String expiredHash = RefreshTokenService.sha256Hex(rawExpired);

        RefreshToken expired = new RefreshToken(user, familyId, expiredHash, FIXED_NOW.minus(Duration.ofSeconds(1)));
        when(refreshTokenRepository.findFamilyIdByTokenHash(expiredHash)).thenReturn(Optional.of(familyId));
        when(refreshTokenRepository.findByTokenHashForUpdate(expiredHash)).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> refreshTokenService.rotate(rawExpired))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_INVALID_REFRESH_TOKEN));

        assertThat(expired.isRevoked()).isFalse();
        assertThat(expired.getRevokedAt()).isNull();
        InOrder order = inOrder(refreshTokenRepository);
        order.verify(refreshTokenRepository).findFamilyIdByTokenHash(expiredHash);
        order.verify(refreshTokenRepository).lockFamily(familyId);
        order.verify(refreshTokenRepository).findByTokenHashForUpdate(expiredHash);
        verify(refreshTokenRepository, never()).saveAndFlush(any());
        verify(refreshTokenRepository, never()).revokeAllActiveByFamilyId(any(), any());
    }

    @Test
    void rotateRejectsUnknownOrBlankToken() {
        assertThatThrownBy(() -> refreshTokenService.rotate("   "))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_INVALID_REFRESH_TOKEN));

        String missingRaw = "unknown-refresh-token";
        when(refreshTokenRepository.findFamilyIdByTokenHash(RefreshTokenService.sha256Hex(missingRaw)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> refreshTokenService.rotate(missingRaw))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_INVALID_REFRESH_TOKEN));
        verify(refreshTokenRepository, never()).lockFamily(any());
    }

    @Test
    void rotateRevokesFamilyWhenUserIsSuspended() {
        UUID userId = UUID.randomUUID();
        User suspended = createUser(userId, "suspended@payflow.dev");
        suspended.suspend();
        UUID familyId = UUID.randomUUID();
        String rawToken = "active-token-for-suspended-user";
        String hash = RefreshTokenService.sha256Hex(rawToken);

        RefreshToken existing = new RefreshToken(suspended, familyId, hash, FIXED_NOW.plus(Duration.ofDays(1)));
        when(refreshTokenRepository.findFamilyIdByTokenHash(hash)).thenReturn(Optional.of(familyId));
        when(refreshTokenRepository.findByTokenHashForUpdate(hash)).thenReturn(Optional.of(existing));
        when(userRepository.findWithRolesById(userId)).thenReturn(Optional.of(suspended));

        assertThatThrownBy(() -> refreshTokenService.rotate(rawToken))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_ACCOUNT_SUSPENDED));

        InOrder order = inOrder(refreshTokenRepository);
        order.verify(refreshTokenRepository).lockFamily(familyId);
        order.verify(refreshTokenRepository).findByTokenHashForUpdate(hash);
        order.verify(refreshTokenRepository).revokeAllActiveByFamilyId(familyId, FIXED_NOW);
    }

    @Test
    void revokeFamilySucceedsForOwnerIsIdempotentForUnknownAndRejectsCrossUser() {
        UUID ownerId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        User owner = createUser(ownerId, "owner@payflow.dev");
        UUID familyId = UUID.randomUUID();
        String rawToken = "owner-refresh-token";
        String hash = RefreshTokenService.sha256Hex(rawToken);
        RefreshToken token = new RefreshToken(owner, familyId, hash, FIXED_NOW.plus(Duration.ofDays(1)));

        when(refreshTokenRepository.findFamilyIdByTokenHash(hash)).thenReturn(Optional.of(familyId));
        when(refreshTokenRepository.findByTokenHashForUpdate(hash)).thenReturn(Optional.of(token));
        refreshTokenService.revokeFamily(ownerId, rawToken);

        InOrder order = inOrder(refreshTokenRepository);
        order.verify(refreshTokenRepository).findFamilyIdByTokenHash(hash);
        order.verify(refreshTokenRepository).lockFamily(familyId);
        order.verify(refreshTokenRepository).findByTokenHashForUpdate(hash);
        order.verify(refreshTokenRepository).revokeAllActiveByFamilyId(eq(familyId), eq(FIXED_NOW));

        assertThatThrownBy(() -> refreshTokenService.revokeFamily(otherUserId, rawToken))
                .isInstanceOf(ForbiddenOperationException.class)
                .satisfies(ex -> assertThat(((ForbiddenOperationException) ex).getErrorCode())
                        .isEqualTo("REFRESH_TOKEN_OWNER_MISMATCH"));

        String unknownRaw = "unknown-logout-token";
        when(refreshTokenRepository.findFamilyIdByTokenHash(RefreshTokenService.sha256Hex(unknownRaw)))
                .thenReturn(Optional.empty());
        refreshTokenService.revokeFamily(ownerId, unknownRaw);
    }

    private static User createUser(UUID id, String email) {
        User user = new User(email, "$2a$12$exampleHashValue", "Test User");
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }
}

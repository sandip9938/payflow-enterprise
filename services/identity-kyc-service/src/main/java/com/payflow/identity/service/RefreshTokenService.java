package com.payflow.identity.service;

import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.identity.domain.RefreshToken;
import com.payflow.identity.domain.User;
import com.payflow.identity.domain.UserStatus;
import com.payflow.identity.repository.RefreshTokenRepository;
import com.payflow.identity.repository.UserRepository;
import com.payflow.identity.security.RefreshTokenProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages cryptographically random opaque refresh tokens stored strictly as SHA-256 hex digests.
 * Implements single-use rotation linked via {@code replaced_by_id} and revokes the entire
 * {@code family_id} whenever replay of a revoked token is detected.
 *
 * <p>Raw refresh tokens and full digests are never logged.</p>
 */
@Service
public class RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);
    private static final int TOKEN_BYTES = 32;
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX_FORMAT = HexFormat.of();

    private final SecureRandom secureRandom = new SecureRandom();
    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final RefreshTokenProperties properties;
    private final Clock clock;

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            UserRepository userRepository,
            RefreshTokenProperties properties,
            Clock clock
    ) {
        this.refreshTokenRepository = Objects.requireNonNull(refreshTokenRepository, "refreshTokenRepository must not be null");
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Newly issued raw refresh token paired with persisted metadata.
     * Raw token values are intentionally redacted from {@link #toString()}.
     */
    public record IssuedRefreshToken(
            String rawToken,
            Instant expiresAt,
            UUID familyId,
            User user
    ) {
        @Override
        public String toString() {
            return "IssuedRefreshToken[rawToken=***REDACTED***"
                    + ", expiresAt=" + expiresAt
                    + ", familyId=" + familyId + "]";
        }
    }

    /**
     * Issues a new refresh token in a brand-new token family (used on register and login).
     */
    @Transactional
    public IssuedRefreshToken issueNewFamily(User user) {
        Objects.requireNonNull(user, "user must not be null");
        Instant now = clock.instant();
        UUID familyId = UUID.randomUUID();
        String rawToken = generateRawToken();
        String tokenHash = sha256Hex(rawToken);
        Instant expiresAt = now.plus(properties.ttl());

        RefreshToken entity = new RefreshToken(user, familyId, tokenHash, expiresAt);
        refreshTokenRepository.saveAndFlush(entity);

        return new IssuedRefreshToken(rawToken, expiresAt, familyId, user);
    }

    /**
     * Rotates an active refresh token into a new token within the same {@code family_id}.
     * Acquires a transaction-scoped advisory lock on {@code family_id} before locking the row so
     * concurrent rotations, replay detections, and logouts for the same family serialize cleanly.
     *
     * <p>Revocations MUST commit even when {@link AuthenticationFailedException} is thrown,
     * hence {@code noRollbackFor = AuthenticationFailedException.class}.</p>
     */
    @Transactional(noRollbackFor = AuthenticationFailedException.class)
    public IssuedRefreshToken rotate(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw AuthenticationFailedException.invalidRefreshToken();
        }

        Instant now = clock.instant();
        String tokenHash = sha256Hex(rawRefreshToken);

        UUID familyId = refreshTokenRepository.findFamilyIdByTokenHash(tokenHash)
                .orElseThrow(AuthenticationFailedException::invalidRefreshToken);
        refreshTokenRepository.lockFamily(familyId);

        RefreshToken existing = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(AuthenticationFailedException::invalidRefreshToken);
        UUID userId = existing.getUser().getId();

        if (existing.isRevoked()) {
            int revokedCount = refreshTokenRepository.revokeAllActiveByFamilyId(familyId, now);
            log.warn("Refresh token replay detected; revoked token family [familyId={}, userId={}, revokedCount={}]",
                    familyId, userId, revokedCount);
            throw AuthenticationFailedException.refreshTokenReused();
        }

        if (existing.isExpired(now)) {
            log.debug("Rejected expired refresh token [familyId={}, userId={}]", familyId, userId);
            throw AuthenticationFailedException.invalidRefreshToken();
        }

        User user = userRepository.findWithRolesById(userId)
                .orElseThrow(AuthenticationFailedException::invalidRefreshToken);

        if (user.getStatus() != UserStatus.ACTIVE) {
            int revokedCount = refreshTokenRepository.revokeAllActiveByFamilyId(familyId, now);
            log.warn("Suspended user attempted refresh; revoked token family [familyId={}, userId={}, revokedCount={}]",
                    familyId, userId, revokedCount);
            throw AuthenticationFailedException.accountSuspended();
        }

        String newRawToken = generateRawToken();
        String newTokenHash = sha256Hex(newRawToken);
        Instant newExpiresAt = now.plus(properties.ttl());

        RefreshToken replacement = new RefreshToken(user, familyId, newTokenHash, newExpiresAt);
        replacement = refreshTokenRepository.saveAndFlush(replacement);

        existing.markReplacedBy(replacement, now);
        refreshTokenRepository.saveAndFlush(existing);

        return new IssuedRefreshToken(newRawToken, newExpiresAt, familyId, user);
    }

    /**
     * Revokes all active tokens belonging to the family of {@code rawRefreshToken}.
     * Unknown tokens are treated as an idempotent no-op. If the token belongs to a different
     * user, revocation is refused with {@link ForbiddenOperationException}.
     */
    @Transactional
    public void revokeFamily(UUID currentUserId, String rawRefreshToken) {
        Objects.requireNonNull(currentUserId, "currentUserId must not be null");
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }

        String tokenHash = sha256Hex(rawRefreshToken);
        Optional<UUID> maybeFamilyId = refreshTokenRepository.findFamilyIdByTokenHash(tokenHash);
        if (maybeFamilyId.isEmpty()) {
            return;
        }

        UUID familyId = maybeFamilyId.get();
        refreshTokenRepository.lockFamily(familyId);

        Optional<RefreshToken> maybeToken = refreshTokenRepository.findByTokenHashForUpdate(tokenHash);
        if (maybeToken.isEmpty()) {
            return;
        }

        RefreshToken token = maybeToken.get();
        UUID ownerUserId = token.getUser().getId();
        if (!currentUserId.equals(ownerUserId)) {
            log.warn("Rejected cross-user logout attempt [actorUserId={}, tokenOwnerId={}]",
                    currentUserId, ownerUserId);
            throw new ForbiddenOperationException(
                    "REFRESH_TOKEN_OWNER_MISMATCH",
                    "You do not have permission to revoke this refresh token."
            );
        }

        Instant now = clock.instant();
        int revokedCount = refreshTokenRepository.revokeAllActiveByFamilyId(familyId, now);
        log.info("Revoked refresh token family on logout [familyId={}, userId={}, revokedCount={}]",
                familyId, ownerUserId, revokedCount);
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return BASE64_URL.encodeToString(bytes);
    }

    public static String sha256Hex(String rawToken) {
        Objects.requireNonNull(rawToken, "rawToken must not be null");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HEX_FORMAT.formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", ex);
        }
    }
}

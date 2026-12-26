package com.payflow.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityDomainTest {

    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);
    private static final String HASH_C = "c".repeat(64);

    @Test
    void userNormalizesEmailAndProtectsSecretInToString() {
        String secretHash = "$2a$12$superSecretBcryptHashValue";
        User user = new User("  Alice.Smith@PayFlow.Dev  ", secretHash, "  Alice Smith  ");

        assertThat(user.getEmail()).isEqualTo("alice.smith@payflow.dev");
        assertThat(user.getFullName()).isEqualTo("Alice Smith");
        assertThat(user.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(user.toString()).doesNotContain(secretHash);
    }

    @Test
    void userRejectsBlankFieldsAndNullStatus() {
        assertThatThrownBy(() -> new User("   ", "hash", "Alice"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new User("alice@payflow.dev", "", "Alice"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new User("alice@payflow.dev", "hash", " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new User("alice@payflow.dev", "hash", "Alice", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void userRolesCollectionIsUnmodifiableAndSupportsAddRemove() {
        User user = new User("alice@payflow.dev", "hash", "Alice");
        Role userRole = new Role(RoleName.ROLE_USER);
        Role merchantRole = new Role(RoleName.ROLE_MERCHANT);

        user.addRole(userRole);
        user.addRole(new Role(RoleName.ROLE_USER));
        user.addRole(merchantRole);

        assertThat(user.getRoles()).containsExactlyInAnyOrder(userRole, merchantRole);
        assertThatThrownBy(() -> user.getRoles().add(new Role(RoleName.ROLE_ADMIN)))
                .isInstanceOf(UnsupportedOperationException.class);

        user.removeRole(merchantRole);
        assertThat(user.getRoles()).containsExactly(userRole);
    }

    @Test
    void userSupportsStatusTransitionsAndTransientEqualityContract() {
        User first = new User("alice@payflow.dev", "hash", "Alice");
        User second = new User("alice@payflow.dev", "hash", "Alice");

        assertThat(first).isEqualTo(first);
        assertThat(first).isNotEqualTo(second);

        first.suspend();
        assertThat(first.getStatus()).isEqualTo(UserStatus.SUSPENDED);

        first.activate();
        assertThat(first.getStatus()).isEqualTo(UserStatus.ACTIVE);

        first.updateFullName("  Alice Cooper  ");
        first.updatePasswordHash("newHash");
        assertThat(first.getFullName()).isEqualTo("Alice Cooper");
        assertThat(first.getPasswordHash()).isEqualTo("newHash");
    }

    @Test
    void roleUsesNameForEqualityAndRejectsNullName() {
        assertThatThrownBy(() -> new Role(null))
                .isInstanceOf(NullPointerException.class);

        Role first = new Role(RoleName.ROLE_ADMIN);
        Role second = new Role(RoleName.ROLE_ADMIN);
        Role other = new Role(RoleName.ROLE_AUDITOR);

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first).isNotEqualTo(other);
    }

    @Test
    void refreshTokenValidatesSha256HashAndHidesHashInToString() {
        User user = new User("alice@payflow.dev", "hash", "Alice");
        UUID familyId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plusSeconds(3600);

        assertThatThrownBy(() -> new RefreshToken(user, familyId, "raw-token", expiresAt))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshToken(user, familyId, "A".repeat(64), expiresAt))
                .isInstanceOf(IllegalArgumentException.class);

        RefreshToken token = new RefreshToken(user, familyId, HASH_A, expiresAt);
        assertThat(token.toString()).doesNotContain(HASH_A);
    }

    @Test
    void refreshTokenTracksExpiryRevocationAndRotation() {
        User user = new User("alice@payflow.dev", "hash", "Alice");
        UUID familyId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T12:00:00Z");

        RefreshToken original = new RefreshToken(user, familyId, HASH_A, now.plusSeconds(600));
        RefreshToken replacement = new RefreshToken(user, familyId, HASH_B, now.plusSeconds(1200));
        RefreshToken third = new RefreshToken(user, familyId, HASH_C, now.plusSeconds(1800));

        assertThat(original.isActive(now)).isTrue();
        assertThat(original.isExpired(now.plusSeconds(600))).isTrue();
        assertThat(original.isActive(now.plusSeconds(600))).isFalse();

        assertThatThrownBy(() -> original.markReplacedBy(original, now))
                .isInstanceOf(IllegalArgumentException.class);

        original.markReplacedBy(replacement, now);
        assertThat(original.isRevoked()).isTrue();
        assertThat(original.getRevokedAt()).isEqualTo(now);
        assertThat(original.getReplacedBy()).isEqualTo(replacement);
        assertThat(original.isActive(now)).isFalse();

        // Calling revoke again preserves the original timestamp
        original.revoke(now.plusSeconds(30));
        assertThat(original.getRevokedAt()).isEqualTo(now);

        assertThatThrownBy(() -> original.markReplacedBy(third, now.plusSeconds(60)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refreshTokenRejectsCrossFamilyCrossUserAndAlreadyRevokedReplacement() {
        User alice = new User("alice@payflow.dev", "hash", "Alice");
        User bob = new User("bob@payflow.dev", "hash", "Bob");
        UUID familyId = UUID.randomUUID();
        UUID otherFamilyId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-24T12:00:00Z");

        RefreshToken original = new RefreshToken(alice, familyId, HASH_A, now.plusSeconds(600));
        RefreshToken wrongFamily = new RefreshToken(alice, otherFamilyId, HASH_B, now.plusSeconds(1200));
        RefreshToken wrongUser = new RefreshToken(bob, familyId, HASH_B, now.plusSeconds(1200));
        RefreshToken validReplacement = new RefreshToken(alice, familyId, HASH_C, now.plusSeconds(1200));

        assertThatThrownBy(() -> original.markReplacedBy(wrongFamily, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("same token family");
        assertThat(original.isRevoked()).isFalse();
        assertThat(original.getReplacedBy()).isNull();

        assertThatThrownBy(() -> original.markReplacedBy(wrongUser, now))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("same user");
        assertThat(original.isRevoked()).isFalse();
        assertThat(original.getReplacedBy()).isNull();

        original.revoke(now);
        assertThatThrownBy(() -> original.markReplacedBy(validReplacement, now.plusSeconds(30)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already revoked");
        assertThat(original.getReplacedBy()).isNull();
        assertThat(original.getRevokedAt()).isEqualTo(now);
    }
}

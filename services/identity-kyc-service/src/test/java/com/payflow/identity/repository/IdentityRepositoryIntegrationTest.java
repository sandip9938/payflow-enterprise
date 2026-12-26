package com.payflow.identity.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.identity.domain.RefreshToken;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.User;
import com.payflow.identity.domain.UserStatus;
import com.payflow.support.AbstractIntegrationTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class IdentityRepositoryIntegrationTest extends AbstractIntegrationTest {

    private static final String HASH_1 = "1".repeat(64);
    private static final String HASH_2 = "2".repeat(64);
    private static final String HASH_3 = "3".repeat(64);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @AfterEach
    void cleanUpTestData() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void flywayV2SeedsAllFourRolesIdempotently() {
        Boolean applied = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '2'",
                Boolean.class);
        assertThat(applied).isTrue();

        // Re-running the seed statement must remain a no-op
        jdbcTemplate.update(
                """
                INSERT INTO roles (name)
                VALUES
                    ('ROLE_USER'),
                    ('ROLE_MERCHANT'),
                    ('ROLE_ADMIN'),
                    ('ROLE_AUDITOR')
                ON CONFLICT (name) DO NOTHING
                """);

        assertThat(roleRepository.findAll())
                .extracting(Role::getName)
                .containsExactlyInAnyOrder(
                        RoleName.ROLE_USER,
                        RoleName.ROLE_MERCHANT,
                        RoleName.ROLE_ADMIN,
                        RoleName.ROLE_AUDITOR);
    }

    @Test
    void persistsUserWithMultipleRolesAndLoadsViaEntityGraph() {
        Role userRole = roleRepository.findByName(RoleName.ROLE_USER).orElseThrow();
        Role merchantRole = roleRepository.findByName(RoleName.ROLE_MERCHANT).orElseThrow();

        User user = new User("Alice@PayFlow.Dev", "$2a$12$exampleHashValue", "Alice Merchant");
        user.addRole(userRole);
        user.addRole(merchantRole);

        User saved = userRepository.saveAndFlush(user);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getEmail()).isEqualTo("alice@payflow.dev");
        assertThat(saved.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isEqualTo(saved.getCreatedAt());

        assertThat(userRepository.existsByEmail("alice@payflow.dev")).isTrue();
        assertThat(userRepository.findByEmail("alice@payflow.dev")).isPresent();

        User loadedByEmail = userRepository.findWithRolesByEmail("alice@payflow.dev").orElseThrow();
        assertThat(loadedByEmail.getRoles())
                .extracting(Role::getName)
                .containsExactlyInAnyOrder(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT);

        User loadedById = userRepository.findWithRolesById(saved.getId()).orElseThrow();
        assertThat(loadedById.getRoles())
                .extracting(Role::getName)
                .containsExactlyInAnyOrder(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT);

        Integer joinRowCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_roles WHERE user_id = ?",
                Integer.class,
                saved.getId());
        assertThat(joinRowCount).isEqualTo(2);

        // Removing a role updates user_roles without deleting the role catalog row
        transactionTemplate.executeWithoutResult(status -> {
            User managed = userRepository.findWithRolesById(saved.getId()).orElseThrow();
            managed.removeRole(merchantRole);
            userRepository.saveAndFlush(managed);
        });

        Integer remainingJoinRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_roles WHERE user_id = ?",
                Integer.class,
                saved.getId());
        assertThat(remainingJoinRows).isEqualTo(1);
        assertThat(roleRepository.findByName(RoleName.ROLE_MERCHANT)).isPresent();
    }

    @Test
    void enforcesUniqueEmailCaseInsensitivelyAndValidStatusCheck() {
        userRepository.saveAndFlush(new User("bob@payflow.dev", "$2a$12$hash1", "Bob"));

        User duplicate = new User("BOB@payflow.dev", "$2a$12$hash2", "Bob Duplicate");
        assertThatThrownBy(() -> userRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO users (email, password_hash, full_name, status)
                VALUES ('BOB@PayFlow.Dev', '$2a$12$hash3', 'Bob Mixed Case', 'ACTIVE')
                """))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO users (email, password_hash, full_name, status)
                VALUES ('MixedCase@PayFlow.Dev', '$2a$12$hash4', 'Mixed Case', 'ACTIVE')
                """))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO users (email, password_hash, full_name, status)
                VALUES (' bob2@payflow.dev ', '$2a$12$hash5', 'Padded Email', 'ACTIVE')
                """))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO users (email, password_hash, full_name, status)
                VALUES ('carol@payflow.dev', '$2a$12$hash6', 'Carol', 'UNKNOWN')
                """))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void persistsRefreshTokenRotationChainAndQueriesActiveAndFamilyTokens() {
        User user = userRepository.saveAndFlush(new User("charlie@payflow.dev", "$2a$12$hash", "Charlie"));
        UUID familyId = UUID.randomUUID();
        UUID otherFamilyId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
        Instant rotatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

        RefreshToken first = refreshTokenRepository.saveAndFlush(
                new RefreshToken(user, familyId, HASH_1, expiresAt));
        RefreshToken second = refreshTokenRepository.saveAndFlush(
                new RefreshToken(user, familyId, HASH_2, expiresAt));
        RefreshToken separateFamily = refreshTokenRepository.saveAndFlush(
                new RefreshToken(user, otherFamilyId, HASH_3, expiresAt));

        assertThat(first.getId()).isNotNull();
        assertThat(first.getCreatedAt()).isNotNull();

        first.markReplacedBy(second, rotatedAt);
        refreshTokenRepository.saveAndFlush(first);

        RefreshToken fetched = refreshTokenRepository.findByTokenHash(HASH_1).orElseThrow();
        assertThat(fetched.isRevoked()).isTrue();
        assertThat(fetched.getRevokedAt()).isEqualTo(rotatedAt);
        assertThat(fetched.getReplacedBy().getId()).isEqualTo(second.getId());

        List<RefreshToken> familyTokens = refreshTokenRepository.findAllByFamilyId(familyId);
        assertThat(familyTokens)
                .extracting(RefreshToken::getId)
                .containsExactlyInAnyOrder(first.getId(), second.getId());

        List<RefreshToken> activeTokens = refreshTokenRepository.findAllByUserIdAndRevokedAtIsNull(user.getId());
        assertThat(activeTokens)
                .extracting(RefreshToken::getId)
                .containsExactlyInAnyOrder(second.getId(), separateFamily.getId());
    }

    @Test
    void enforcesUniqueTokenHashSha256CheckAndNoSelfReplacement() {
        User user = userRepository.saveAndFlush(new User("dana@payflow.dev", "$2a$12$hash", "Dana"));
        UUID familyId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(1, ChronoUnit.DAYS);

        RefreshToken token = refreshTokenRepository.saveAndFlush(
                new RefreshToken(user, familyId, HASH_1, expiresAt));
        RefreshToken replacement = refreshTokenRepository.saveAndFlush(
                new RefreshToken(user, familyId, HASH_2, expiresAt));

        RefreshToken duplicate = new RefreshToken(user, UUID.randomUUID(), HASH_1, expiresAt);
        assertThatThrownBy(() -> refreshTokenRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO refresh_tokens (user_id, family_id, token_hash, expires_at)
                VALUES (?, ?, 'not-a-sha256-digest', NOW() + INTERVAL '1 day')
                """,
                user.getId(),
                familyId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE refresh_tokens SET replaced_by_id = id WHERE id = ?",
                token.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE refresh_tokens SET replaced_by_id = ? WHERE id = ?",
                replacement.getId(),
                token.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

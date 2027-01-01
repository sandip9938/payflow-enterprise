package com.payflow.identity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.identity.api.AuthResponse;
import com.payflow.identity.api.LoginRequest;
import com.payflow.identity.api.LogoutRequest;
import com.payflow.identity.api.RefreshTokenRequest;
import com.payflow.identity.api.RegisterRequest;
import com.payflow.identity.api.UserProfileResponse;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.User;
import com.payflow.identity.domain.UserStatus;
import com.payflow.identity.repository.RoleRepository;
import com.payflow.identity.repository.UserRepository;
import com.payflow.identity.security.JwtProperties;
import com.payflow.identity.security.JwtTokenService;
import com.payflow.identity.service.RefreshTokenService.IssuedRefreshToken;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T10:00:00Z");
    private static final String TEST_SECRET = "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final Duration ACCESS_TTL = Duration.ofMinutes(15);

    @Mock
    private UserRepository userRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private RefreshTokenService refreshTokenService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private PasswordEncoder passwordEncoder;
    private AtomicBoolean insideTransaction;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        insideTransaction = new AtomicBoolean(false);
        BCryptPasswordEncoder delegate = new BCryptPasswordEncoder(12);
        passwordEncoder = new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                assertThat(insideTransaction.get())
                        .as("BCrypt encode must execute outside DB transaction")
                        .isFalse();
                return delegate.encode(rawPassword);
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                assertThat(insideTransaction.get())
                        .as("BCrypt matches must execute outside DB transaction")
                        .isFalse();
                return delegate.matches(rawPassword, encodedPassword);
            }
        };
        TransactionOperations transactionOperations = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                insideTransaction.set(true);
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    insideTransaction.set(false);
                }
            }
        };
        JwtProperties jwtProperties = new JwtProperties(TEST_SECRET, "payflow-enterprise", ACCESS_TTL);
        JwtTokenService jwtTokenService = new JwtTokenService(jwtProperties, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        authService = new AuthService(
                userRepository,
                roleRepository,
                passwordEncoder,
                jwtTokenService,
                jwtProperties,
                refreshTokenService,
                transactionOperations,
                eventPublisher
        );
    }

    @Test
    void registerNormalizesEmailAssignsRoleUserAndIssuesTokenPair() {
        Role userRole = new Role(RoleName.ROLE_USER);
        UUID userId = UUID.randomUUID();
        UUID familyId = UUID.randomUUID();
        Instant refreshExpiry = FIXED_NOW.plus(Duration.ofDays(7));

        when(userRepository.existsByEmail("alice@payflow.dev")).thenReturn(false);
        when(roleRepository.findByName(RoleName.ROLE_USER)).thenReturn(Optional.of(userRole));
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            ReflectionTestUtils.setField(user, "id", userId);
            ReflectionTestUtils.setField(user, "createdAt", FIXED_NOW);
            return user;
        });
        when(refreshTokenService.issueNewFamily(any(User.class))).thenAnswer(invocation ->
                new IssuedRefreshToken("raw-refresh-token", refreshExpiry, familyId, invocation.getArgument(0)));

        RegisterRequest request = new RegisterRequest("  Alice@PayFlow.Dev  ", "StrongP@ssword123!", "  Alice Doe  ");
        assertThat(request.toString()).doesNotContain("StrongP@ssword123!").contains("***REDACTED***");

        AuthResponse response = authService.register(request);

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(900L);
        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isEqualTo("raw-refresh-token");
        assertThat(response.refreshTokenExpiresAt()).isEqualTo(refreshExpiry);
        assertThat(response.toString())
                .doesNotContain(response.accessToken())
                .doesNotContain(response.refreshToken())
                .contains("***REDACTED***");

        UserProfileResponse profile = response.user();
        assertThat(profile.id()).isEqualTo(userId);
        assertThat(profile.email()).isEqualTo("alice@payflow.dev");
        assertThat(profile.fullName()).isEqualTo("Alice Doe");
        assertThat(profile.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(profile.roles()).containsExactly(RoleName.ROLE_USER);
        verify(eventPublisher).publishEvent(new UserRegisteredEvent(userId, "alice@payflow.dev"));
    }

    @Test
    void registerRejectsDuplicateEmailAndTranslatesConcurrentUniqueViolation() {
        RegisterRequest request = new RegisterRequest("dup@payflow.dev", "StrongP@ssword123!", "Dup User");

        when(userRepository.existsByEmail("dup@payflow.dev")).thenReturn(true);
        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(ConflictException.class)
                .satisfies(ex -> assertThat(((ConflictException) ex).getErrorCode())
                        .isEqualTo("EMAIL_ALREADY_EXISTS"));

        when(userRepository.existsByEmail("dup@payflow.dev")).thenReturn(false);
        when(roleRepository.findByName(RoleName.ROLE_USER)).thenReturn(Optional.of(new Role(RoleName.ROLE_USER)));
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(
                new DataIntegrityViolationException("duplicate key value violates unique constraint \"uk_users_email\""));

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(ConflictException.class)
                .satisfies(ex -> assertThat(((ConflictException) ex).getErrorCode())
                        .isEqualTo("EMAIL_ALREADY_EXISTS"));

        when(userRepository.saveAndFlush(any(User.class))).thenThrow(
                new DataIntegrityViolationException("violates check constraint \"chk_users_full_name_not_blank\""));
        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void loginRejectsUnknownEmailAndWrongPasswordAndSuspendedUser() {
        when(userRepository.findWithRolesByEmail("missing@payflow.dev")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.login(new LoginRequest("missing@payflow.dev", "StrongP@ssword123!")))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_INVALID_CREDENTIALS));

        User user = new User("bob@payflow.dev", passwordEncoder.encode("CorrectP@ss123!"), "Bob");
        UUID bobId = UUID.randomUUID();
        ReflectionTestUtils.setField(user, "id", bobId);
        user.addRole(new Role(RoleName.ROLE_USER));
        when(userRepository.findWithRolesByEmail("bob@payflow.dev")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("bob@payflow.dev", "WrongP@ssword123!")))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_INVALID_CREDENTIALS));

        user.suspend();
        assertThatThrownBy(() -> authService.login(new LoginRequest("bob@payflow.dev", "CorrectP@ss123!")))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_ACCOUNT_SUSPENDED));

        user.activate();
        UUID familyId = UUID.randomUUID();
        Instant refreshExpiry = FIXED_NOW.plus(Duration.ofDays(7));
        when(userRepository.findWithRolesById(bobId)).thenReturn(Optional.of(user));
        when(refreshTokenService.issueNewFamily(user))
                .thenReturn(new IssuedRefreshToken("bob-refresh-token", refreshExpiry, familyId, user));

        AuthResponse loginResponse = authService.login(new LoginRequest("bob@payflow.dev", "CorrectP@ss123!"));
        assertThat(loginResponse.refreshToken()).isEqualTo("bob-refresh-token");
        assertThat(loginResponse.user().id()).isEqualTo(bobId);
    }

    @Test
    void loginReChecksUserStatusInsideWriteTransaction() {
        UUID userId = UUID.randomUUID();
        User activeSnapshot = new User("race@payflow.dev", passwordEncoder.encode("CorrectP@ss123!"), "Race");
        ReflectionTestUtils.setField(activeSnapshot, "id", userId);
        activeSnapshot.addRole(new Role(RoleName.ROLE_USER));

        User suspendedNow = new User("race@payflow.dev", activeSnapshot.getPasswordHash(), "Race");
        ReflectionTestUtils.setField(suspendedNow, "id", userId);
        suspendedNow.suspend();

        when(userRepository.findWithRolesByEmail("race@payflow.dev")).thenReturn(Optional.of(activeSnapshot));
        when(userRepository.findWithRolesById(userId)).thenReturn(Optional.of(suspendedNow));

        assertThatThrownBy(() -> authService.login(new LoginRequest("race@payflow.dev", "CorrectP@ss123!")))
                .isInstanceOf(AuthenticationFailedException.class)
                .satisfies(ex -> assertThat(((AuthenticationFailedException) ex).getErrorCode())
                        .isEqualTo(AuthenticationFailedException.CODE_ACCOUNT_SUSPENDED));
    }

    @Test
    void refreshAndLogoutAndMeDelegateCleanly() {
        UUID userId = UUID.randomUUID();
        User user = new User("carol@payflow.dev", "$2a$12$hash", "Carol");
        ReflectionTestUtils.setField(user, "id", userId);
        ReflectionTestUtils.setField(user, "createdAt", FIXED_NOW);
        user.addRole(new Role(RoleName.ROLE_USER));
        user.addRole(new Role(RoleName.ROLE_MERCHANT));

        Instant expiry = FIXED_NOW.plus(Duration.ofDays(7));
        when(refreshTokenService.rotate("old-token"))
                .thenReturn(new IssuedRefreshToken("new-token", expiry, UUID.randomUUID(), user));

        AuthResponse refreshed = authService.refresh(new RefreshTokenRequest("old-token"));
        assertThat(refreshed.refreshToken()).isEqualTo("new-token");
        assertThat(refreshed.user().roles()).containsExactlyInAnyOrder(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT);

        authService.logout(userId, new LogoutRequest("new-token"));
        verify(refreshTokenService).revokeFamily(userId, "new-token");

        when(userRepository.findWithRolesById(userId)).thenReturn(Optional.of(user));
        UserProfileResponse profile = authService.getCurrentUserProfile(userId);
        assertThat(profile.id()).isEqualTo(userId);
        assertThat(profile.email()).isEqualTo("carol@payflow.dev");

        UUID unknownId = UUID.randomUUID();
        when(userRepository.findWithRolesById(unknownId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.getCurrentUserProfile(unknownId))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}

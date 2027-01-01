package com.payflow.identity.service;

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
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Orchestrates user registration, login, rotating refresh token exchange, logout revocation,
 * and authenticated profile lookup.
 *
 * <p>BCrypt hashing and verification intentionally execute outside database transactions so
 * HikariCP connections are never held during CPU-intensive password hashing. Passwords, password
 * hashes, access JWTs, and refresh tokens are never logged.</p>
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final String EMAIL_ALREADY_EXISTS_CODE = "EMAIL_ALREADY_EXISTS";
    private static final String EMAIL_ALREADY_EXISTS_TITLE = "Email Already Registered";
    private static final String EMAIL_ALREADY_EXISTS_DETAIL = "An account with this email already exists.";
    // Pre-computed BCrypt(12) hash used to equalize login timing when no user matches the email.
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$12$R9h/cIPz0gi.URNNX3kh2OPST9/PgBkqquzi.Ss7KIUgO2t0jWMUW";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final JwtProperties jwtProperties;
    private final RefreshTokenService refreshTokenService;
    private final TransactionOperations transactionOperations;
    private final ApplicationEventPublisher eventPublisher;

    public AuthService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            JwtProperties jwtProperties,
            RefreshTokenService refreshTokenService,
            TransactionOperations transactionOperations,
            ApplicationEventPublisher eventPublisher
    ) {
        this.userRepository = Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.roleRepository = Objects.requireNonNull(roleRepository, "roleRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.jwtTokenService = Objects.requireNonNull(jwtTokenService, "jwtTokenService must not be null");
        this.jwtProperties = Objects.requireNonNull(jwtProperties, "jwtProperties must not be null");
        this.refreshTokenService = Objects.requireNonNull(refreshTokenService, "refreshTokenService must not be null");
        this.transactionOperations = Objects.requireNonNull(transactionOperations, "transactionOperations must not be null");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
    }

    /**
     * Registers a new customer with {@link RoleName#ROLE_USER} and issues an initial token pair.
     * BCrypt password encoding runs outside any DB transaction.
     */
    public AuthResponse register(RegisterRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        String normalizedEmail = User.normalizeEmail(request.email());

        // Fast pre-check outside the write transaction to avoid wasting BCrypt CPU on obvious duplicates.
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw duplicateEmailConflict();
        }

        String passwordHash = passwordEncoder.encode(request.password());

        return Objects.requireNonNull(transactionOperations.execute(status -> {
            if (userRepository.existsByEmail(normalizedEmail)) {
                throw duplicateEmailConflict();
            }

            Role defaultRole = roleRepository.findByName(RoleName.ROLE_USER)
                    .orElseThrow(() -> new IllegalStateException("Required role ROLE_USER is not seeded"));

            User user = new User(normalizedEmail, passwordHash, request.fullName());
            user.addRole(defaultRole);

            User saved;
            try {
                saved = userRepository.saveAndFlush(user);
            } catch (DataIntegrityViolationException ex) {
                if (isEmailUniqueConstraintViolation(ex)) {
                    throw duplicateEmailConflict();
                }
                throw ex;
            }

            IssuedRefreshToken refreshToken = refreshTokenService.issueNewFamily(saved);
            String accessToken = generateAccessToken(saved);
            eventPublisher.publishEvent(new UserRegisteredEvent(saved.getId(), saved.getEmail()));

            log.info("Registered new user [userId={}]", saved.getId());
            return toAuthResponse(saved, accessToken, refreshToken);
        }));
    }

    /**
     * Authenticates an active user by email and password and issues a new token family.
     * BCrypt verification runs outside any DB transaction.
     */
    public AuthResponse login(LoginRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        String normalizedEmail = User.normalizeEmail(request.email());

        User user = userRepository.findWithRolesByEmail(normalizedEmail).orElse(null);
        String hashToVerify = user != null ? user.getPasswordHash() : DUMMY_BCRYPT_HASH;
        boolean passwordMatches = passwordEncoder.matches(request.password(), hashToVerify);

        if (user == null || !passwordMatches) {
            throw AuthenticationFailedException.invalidCredentials();
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw AuthenticationFailedException.accountSuspended();
        }

        UUID userId = user.getId();
        return Objects.requireNonNull(transactionOperations.execute(status -> {
            User activeUser = userRepository.findWithRolesById(userId)
                    .orElseThrow(AuthenticationFailedException::invalidCredentials);
            if (activeUser.getStatus() != UserStatus.ACTIVE) {
                throw AuthenticationFailedException.accountSuspended();
            }

            IssuedRefreshToken refreshToken = refreshTokenService.issueNewFamily(activeUser);
            String accessToken = generateAccessToken(activeUser);

            log.info("User logged in [userId={}, familyId={}]", activeUser.getId(), refreshToken.familyId());
            return toAuthResponse(activeUser, accessToken, refreshToken);
        }));
    }

    /**
     * Exchanges a valid refresh token for a rotated token pair.
     * Commits family revocation even when rejecting replay or suspended-user attempts.
     */
    @Transactional(noRollbackFor = AuthenticationFailedException.class)
    public AuthResponse refresh(RefreshTokenRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        IssuedRefreshToken rotated = refreshTokenService.rotate(request.refreshToken());
        User user = rotated.user();
        String accessToken = generateAccessToken(user);

        log.debug("Rotated refresh token [userId={}, familyId={}]", user.getId(), rotated.familyId());
        return toAuthResponse(user, accessToken, rotated);
    }

    /**
     * Revokes the refresh token family referenced by the authenticated caller.
     */
    @Transactional
    public void logout(UUID currentUserId, LogoutRequest request) {
        Objects.requireNonNull(currentUserId, "currentUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");
        refreshTokenService.revokeFamily(currentUserId, request.refreshToken());
    }

    /**
     * Loads the authenticated user's profile and current roles.
     */
    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUserProfile(UUID currentUserId) {
        Objects.requireNonNull(currentUserId, "currentUserId must not be null");
        User user = userRepository.findWithRolesById(currentUserId)
                .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "User account was not found."));
        return UserProfileResponse.from(user);
    }

    private String generateAccessToken(User user) {
        Set<RoleName> roleNames = user.getRoles().stream()
                .map(Role::getName)
                .collect(Collectors.toSet());
        return jwtTokenService.generateAccessToken(user.getId(), roleNames);
    }

    private AuthResponse toAuthResponse(User user, String accessToken, IssuedRefreshToken refreshToken) {
        return new AuthResponse(
                accessToken,
                refreshToken.rawToken(),
                AuthResponse.TOKEN_TYPE_BEARER,
                jwtProperties.accessTokenTtl().toSeconds(),
                refreshToken.expiresAt(),
                UserProfileResponse.from(user)
        );
    }

    private static ConflictException duplicateEmailConflict() {
        return new ConflictException(
                EMAIL_ALREADY_EXISTS_CODE,
                EMAIL_ALREADY_EXISTS_TITLE,
                EMAIL_ALREADY_EXISTS_DETAIL
        );
    }

    private static boolean isEmailUniqueConstraintViolation(DataIntegrityViolationException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("uk_users_email") || lower.contains("ux_users_email_lower")) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}

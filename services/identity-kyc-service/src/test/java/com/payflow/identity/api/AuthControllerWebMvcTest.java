package com.payflow.identity.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.config.SecurityConfig;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.identity.domain.RoleName;
import com.payflow.identity.domain.UserStatus;
import com.payflow.identity.security.JwtTokenService;
import com.payflow.identity.security.ProblemDetailAccessDeniedHandler;
import com.payflow.identity.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.identity.service.AuthService;
import com.payflow.identity.service.AuthenticationFailedException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = AuthController.class)
@Import({
        AuthControllerWebMvcTest.FixedClockConfig.class,
        SecurityConfig.class,
        JwtTokenService.class,
        ProblemDetailAuthenticationEntryPoint.class,
        ProblemDetailAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        CorrelationIdFilter.class
})
@TestPropertySource(properties = {
        "payflow.security.jwt.secret=cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==",
        "payflow.security.jwt.issuer=payflow-enterprise",
        "payflow.security.jwt.access-token-ttl=PT15M",
        "payflow.security.refresh-token.ttl=P7D"
})
class AuthControllerWebMvcTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtTokenService jwtTokenService;

    @MockitoBean
    private AuthService authService;

    @Test
    void registerReturns201WithTokensAndProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        AuthResponse response = sampleAuthResponse(userId, "alice@payflow.dev", Set.of(RoleName.ROLE_USER));
        when(authService.register(any(RegisterRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "alice@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Alice Doe"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.accessToken").value(response.accessToken()))
                .andExpect(jsonPath("$.refreshToken").value(response.refreshToken()))
                .andExpect(jsonPath("$.user.id").value(userId.toString()))
                .andExpect(jsonPath("$.user.email").value("alice@payflow.dev"))
                .andExpect(jsonPath("$.user.roles[0]").value("ROLE_USER"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void registerReturns400WithFieldErrorsForInvalidEmailWeakPasswordAndBlankName() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "not-an-email",
                                "password", "weak",
                                "fullName", " "
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("email")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("password")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("fullName")))
                .andExpect(content().string(not(containsString("weak"))));
    }

    @Test
    void registerAndLoginRejectPasswordExceeding72Utf8Bytes() throws Exception {
        String multiBytePassword = "A1a!" + "\uD83D\uDD10".repeat(20);

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "alice@payflow.dev",
                                "password", multiBytePassword,
                                "fullName", "Alice Doe"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("password")))
                .andExpect(content().string(not(containsString(multiBytePassword))));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "alice@payflow.dev",
                                "password", multiBytePassword
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("password")))
                .andExpect(content().string(not(containsString(multiBytePassword))));
    }

    @Test
    void registerReturns409ProblemDetailOnDuplicateEmail() throws Exception {
        when(authService.register(any(RegisterRequest.class))).thenThrow(
                new ConflictException("EMAIL_ALREADY_EXISTS", "Email Already Registered",
                        "An account with this email already exists."));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "alice@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Alice Doe"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("EMAIL_ALREADY_EXISTS"))
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void loginReturns401WithWwwAuthenticateOnInvalidCredentials() throws Exception {
        when(authService.login(any(LoginRequest.class)))
                .thenThrow(AuthenticationFailedException.invalidCredentials());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "alice@payflow.dev",
                                "password", "WrongP@ssword123!"
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"payflow\""))
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"))
                .andExpect(content().string(not(containsString("WrongP@ssword123!"))));
    }

    @Test
    void refreshReturns401OnReplayAttackWithoutLeakingToken() throws Exception {
        String replayedToken = "replayed-secret-refresh-token-value";
        when(authService.refresh(any(RefreshTokenRequest.class)))
                .thenThrow(AuthenticationFailedException.refreshTokenReused());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", replayedToken))))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"payflow\""))
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_REUSED"))
                .andExpect(content().string(not(containsString(replayedToken))));
    }

    @Test
    void logoutAndMeRequireAuthenticationAndEnforceOwnership() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"some-token\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        UUID userId = UUID.randomUUID();
        String accessToken = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_USER));

        UserProfileResponse profile = new UserProfileResponse(
                userId, "alice@payflow.dev", "Alice Doe", UserStatus.ACTIVE, Set.of(RoleName.ROLE_USER), FIXED_NOW);
        when(authService.getCurrentUserProfile(userId)).thenReturn(profile);

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andExpect(jsonPath("$.email").value("alice@payflow.dev"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_USER"));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"my-refresh-token\"}"))
                .andExpect(status().isNoContent());
        verify(authService).logout(eq(userId), any(LogoutRequest.class));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    @Test
    void logoutReturns403WhenTokenBelongsToAnotherUser() throws Exception {
        UUID userId = UUID.randomUUID();
        String accessToken = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_USER));
        org.mockito.Mockito.doThrow(new ForbiddenOperationException(
                        "REFRESH_TOKEN_OWNER_MISMATCH",
                        "You do not have permission to revoke this refresh token."))
                .when(authService).logout(eq(userId), any(LogoutRequest.class));

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"someone-elses-token\"}"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_OWNER_MISMATCH"));
    }

    private static AuthResponse sampleAuthResponse(UUID userId, String email, Set<RoleName> roles) {
        return new AuthResponse(
                "jwt.access.token",
                "opaque-refresh-token",
                AuthResponse.TOKEN_TYPE_BEARER,
                900L,
                FIXED_NOW.plusSeconds(604800),
                new UserProfileResponse(userId, email, "Alice Doe", UserStatus.ACTIVE, roles, FIXED_NOW)
        );
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }
}

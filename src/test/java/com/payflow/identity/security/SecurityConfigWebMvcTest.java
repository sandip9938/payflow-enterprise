package com.payflow.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.payflow.common.config.SecurityConfig;
import com.payflow.common.exception.GlobalExceptionHandler;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.identity.domain.RoleName;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest(controllers = SecurityConfigWebMvcTest.SecurityProbeController.class)
@Import({
        SecurityConfigWebMvcTest.FixedClockConfig.class,
        SecurityConfigWebMvcTest.SecurityProbeController.class,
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
        "payflow.security.jwt.access-token-ttl=PT15M"
})
class SecurityConfigWebMvcTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final String TEST_SECRET = "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void passwordEncoderUsesBcryptStrength12() {
        assertThat(passwordEncoder).isInstanceOf(BCryptPasswordEncoder.class);
        String hash = passwordEncoder.encode("StrongP@ssword123!");
        assertThat(hash).startsWith("$2a$12$");
        assertThat(passwordEncoder.matches("StrongP@ssword123!", hash)).isTrue();
        assertThat(passwordEncoder.matches("wrong-password", hash)).isFalse();
    }

    @Test
    void unauthenticatedRequestToProtectedEndpointReturnsRfc7807401() throws Exception {
        String correlationId = "corr-unauth-401";

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"payflow\""))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(cookie().doesNotExist("JSESSIONID"))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/unauthorized"))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.instance").value("/api/v1/test/protected"))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void denyByDefaultBlocksUnknownRouteAndWrongMethodOnAuthEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/unknown-resource"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/auth/register"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(post("/actuator/health"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void validJwtPopulatesSecurityContextWithUserUuidAndRoles() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtTokenService.generateAccessToken(userId, Set.of(RoleName.ROLE_USER, RoleName.ROLE_MERCHANT));

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(cookie().doesNotExist("JSESSIONID"))
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.hasUser").value(true))
                .andExpect(jsonPath("$.hasAdmin").value(false));
    }

    @Test
    void methodSecurityReturns403ProblemDetailForInsufficientRoleAndAllowsAdmin() throws Exception {
        String userToken = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));
        String correlationId = "corr-forbidden-403";

        mockMvc.perform(get("/api/v1/test/admin")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/forbidden-operation"))
                .andExpect(jsonPath("$.title").value("Forbidden"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.instance").value("/api/v1/test/admin"))
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"))
                .andExpect(jsonPath("$.correlationId").value(correlationId))
                .andExpect(jsonPath("$.timestamp").exists());

        String adminToken = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN));
        mockMvc.perform(get("/api/v1/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(content().string("admin-ok"));
    }

    @Test
    void expiredJwtReturns401WithTokenExpiredCodeAndDoesNotLeakToken() throws Exception {
        JwtTokenService pastService = new JwtTokenService(
                new JwtProperties(TEST_SECRET, "payflow-enterprise", Duration.ofMinutes(15)),
                Clock.fixed(FIXED_NOW.minus(Duration.ofMinutes(20)), ZoneOffset.UTC)
        );
        String expiredToken = pastService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")))
                .andExpect(jsonPath("$.errorCode").value("TOKEN_EXPIRED"))
                .andExpect(content().string(not(containsString(expiredToken))));
    }

    @Test
    void tamperedAndMalformedAuthorizationHeadersReturn401ProblemDetail() throws Exception {
        String validToken = jwtTokenService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));
        String[] parts = validToken.split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"00000000-0000-0000-0000-000000000001\",\"roles\":[\"ROLE_ADMIN\"]}"
                        .getBytes(StandardCharsets.UTF_8));
        String tamperedToken = parts[0] + "." + forgedPayload + "." + parts[2];

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")))
                .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"))
                .andExpect(content().string(not(containsString(tamperedToken))));

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer   "))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer bad token"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        mockMvc.perform(get("/api/v1/test/protected")
                        .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void publicAuthAndHealthEndpointsArePermittedEvenWithStaleBearerToken() throws Exception {
        JwtTokenService pastService = new JwtTokenService(
                new JwtProperties(TEST_SECRET, "payflow-enterprise", Duration.ofMinutes(15)),
                Clock.fixed(FIXED_NOW.minus(Duration.ofMinutes(20)), ZoneOffset.UTC)
        );
        String expiredToken = pastService.generateAccessToken(UUID.randomUUID(), Set.of(RoleName.ROLE_USER));

        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/register")).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isOk());
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        }
    }

    @RestController
    static class SecurityProbeController {

        @GetMapping("/api/v1/test/protected")
        Map<String, Object> protectedEndpoint() {
            return Map.of(
                    "userId", SecurityUtils.getCurrentUserId().toString(),
                    "hasUser", SecurityUtils.hasRole(RoleName.ROLE_USER),
                    "hasAdmin", SecurityUtils.hasRole(RoleName.ROLE_ADMIN)
            );
        }

        @GetMapping("/api/v1/test/admin")
        @PreAuthorize("hasRole('ADMIN')")
        String adminEndpoint() {
            return "admin-ok";
        }

        @PostMapping("/api/v1/auth/register")
        String register() {
            return "register-ok";
        }

        @PostMapping("/api/v1/auth/login")
        String login() {
            return "login-ok";
        }

        @PostMapping("/api/v1/auth/refresh")
        String refresh() {
            return "refresh-ok";
        }

        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }

        @GetMapping("/actuator/health/readiness")
        String readiness() {
            return "UP";
        }
    }
}

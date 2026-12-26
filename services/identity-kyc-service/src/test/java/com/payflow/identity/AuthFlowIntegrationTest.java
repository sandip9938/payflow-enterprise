package com.payflow.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.identity.domain.RefreshToken;
import com.payflow.identity.repository.RefreshTokenRepository;
import com.payflow.identity.service.RefreshTokenService;
import com.payflow.support.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class AuthFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void fullAuthLifecycleRegisterLoginMeRefreshReplayAttackAndLogout() throws Exception {
        // 1. Register new user
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "  Alice@PayFlow.Dev ",
                                "password", "StrongP@ssword123!",
                                "fullName", "Alice Enterprise"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.email").value("alice@payflow.dev"))
                .andExpect(jsonPath("$.user.roles[0]").value("ROLE_USER"))
                .andReturn();

        JsonNode registerJson = readJson(registerResult);
        String userId = registerJson.get("user").get("id").asText();
        String registerRefreshToken = registerJson.get("refreshToken").asText();

        // Only SHA-256 hash is persisted in PostgreSQL
        RefreshToken storedRegisterToken = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(registerRefreshToken))
                .orElseThrow();
        assertThat(storedRegisterToken.getTokenHash()).isNotEqualTo(registerRefreshToken);
        assertThat(storedRegisterToken.isRevoked()).isFalse();

        // 2. Duplicate email (case-insensitive) returns 409 Conflict
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "ALICE@PAYFLOW.DEV",
                                "password", "AnotherP@ssword123!",
                                "fullName", "Alice Duplicate"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("EMAIL_ALREADY_EXISTS"));

        // 3. Invalid email and weak password return 400 with fieldErrors
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "bad-email",
                                "password", "short",
                                "fullName", "A"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("email")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("password")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("fullName")));

        // 4. Login issues a fresh token pair in a new family
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "alice@payflow.dev",
                                "password", "StrongP@ssword123!"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(userId))
                .andReturn();

        JsonNode loginJson = readJson(loginResult);
        String accessToken = loginJson.get("accessToken").asText();
        String loginRefreshToken = loginJson.get("refreshToken").asText();
        UUID loginFamilyId = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(loginRefreshToken))
                .orElseThrow()
                .getFamilyId();
        assertThat(loginFamilyId).isNotEqualTo(storedRegisterToken.getFamilyId());

        // 5. /me returns authenticated user profile
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId))
                .andExpect(jsonPath("$.email").value("alice@payflow.dev"))
                .andExpect(jsonPath("$.fullName").value("Alice Enterprise"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        // 6. Refresh rotates token pair, revokes old token, and links replaced_by_id
        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", loginRefreshToken))))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode refreshJson = readJson(refreshResult);
        String rotatedRefreshToken = refreshJson.get("refreshToken").asText();
        String rotatedAccessToken = refreshJson.get("accessToken").asText();
        assertThat(rotatedRefreshToken).isNotEqualTo(loginRefreshToken);

        RefreshToken oldToken = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(loginRefreshToken))
                .orElseThrow();
        RefreshToken newToken = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(rotatedRefreshToken))
                .orElseThrow();

        assertThat(oldToken.isRevoked()).isTrue();
        assertThat(oldToken.getReplacedBy().getId()).isEqualTo(newToken.getId());
        assertThat(newToken.getFamilyId()).isEqualTo(loginFamilyId);
        assertThat(newToken.isRevoked()).isFalse();

        // 7. Replay of old rotated token returns 401 and revokes ENTIRE family (committed!)
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", loginRefreshToken))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_REUSED"));

        List<RefreshToken> familyTokens = refreshTokenRepository.findAllByFamilyId(loginFamilyId);
        assertThat(familyTokens).hasSize(2).allMatch(RefreshToken::isRevoked);

        // Unrelated register session family must remain active
        RefreshToken unrelatedSession = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(registerRefreshToken))
                .orElseThrow();
        assertThat(unrelatedSession.isRevoked()).isFalse();

        // Subsequent use of the rotated token must also fail with 401
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", rotatedRefreshToken))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_REUSED"));

        // 8. Logout revokes the caller's remaining session family
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + rotatedAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", registerRefreshToken))))
                .andExpect(status().isNoContent());

        RefreshToken afterLogout = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(registerRefreshToken))
                .orElseThrow();
        assertThat(afterLogout.isRevoked()).isTrue();

        // Replaying the logged-out refresh token must fail with 401
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", registerRefreshToken))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_REUSED"));
    }

    @Test
    void logoutRejectsCrossUserTokenRevocation() throws Exception {
        MvcResult aliceResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "alice.owner@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Alice Owner"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String aliceRefreshToken = readJson(aliceResult).get("refreshToken").asText();

        MvcResult bobResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "bob.other@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Bob Other"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String bobAccessToken = readJson(bobResult).get("accessToken").asText();

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", aliceRefreshToken))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("REFRESH_TOKEN_OWNER_MISMATCH"));

        RefreshToken aliceToken = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(aliceRefreshToken))
                .orElseThrow();
        assertThat(aliceToken.isRevoked()).isFalse();
    }

    @Test
    void concurrentRefreshOfSameTokenAllowsOnlyOneSuccessAndRevokesFamily() throws Exception {
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "race@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Race User"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();

        String refreshToken = readJson(registerResult).get("refreshToken").asText();
        UUID familyId = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(refreshToken))
                .orElseThrow()
                .getFamilyId();

        String payload = json(Map.of("refreshToken", refreshToken));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> first = executor.submit(() -> performRefresh(payload, ready, start));
            Future<Integer> second = executor.submit(() -> performRefresh(payload, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 401);
        }

        List<RefreshToken> familyTokens = refreshTokenRepository.findAllByFamilyId(familyId);
        assertThat(familyTokens).hasSize(2).allMatch(RefreshToken::isRevoked);
    }

    @Test
    void concurrentReplayOfRevokedTokenWithRotationOfActiveTokenLeavesNoActiveTokenInFamily() throws Exception {
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "replay-race@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Replay Race User"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();

        String t0 = readJson(registerResult).get("refreshToken").asText();
        UUID familyId = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(t0))
                .orElseThrow()
                .getFamilyId();

        // Rotate T0 -> T1 so T0 is revoked and T1 is active
        MvcResult rotateResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", t0))))
                .andExpect(status().isOk())
                .andReturn();
        String t1 = readJson(rotateResult).get("refreshToken").asText();

        String replayPayload = json(Map.of("refreshToken", t0));
        String rotatePayload = json(Map.of("refreshToken", t1));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> replayFuture = executor.submit(() -> performRefresh(replayPayload, ready, start));
            Future<Integer> rotateFuture = executor.submit(() -> performRefresh(rotatePayload, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int replayStatus = replayFuture.get(10, TimeUnit.SECONDS);
            int rotateStatus = rotateFuture.get(10, TimeUnit.SECONDS);
            assertThat(replayStatus).isEqualTo(401);
            assertThat(rotateStatus).isIn(200, 401);
        }

        List<RefreshToken> familyTokens = refreshTokenRepository.findAllByFamilyId(familyId);
        assertThat(familyTokens).isNotEmpty().allMatch(RefreshToken::isRevoked);
    }

    @Test
    void concurrentLogoutWithRotationOfActiveTokenLeavesNoActiveTokenInFamily() throws Exception {
        MvcResult registerResult = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "logout-race@payflow.dev",
                                "password", "StrongP@ssword123!",
                                "fullName", "Logout Race User"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode registerJson = readJson(registerResult);
        String accessToken = registerJson.get("accessToken").asText();
        String t1 = registerJson.get("refreshToken").asText();
        UUID familyId = refreshTokenRepository
                .findByTokenHash(RefreshTokenService.sha256Hex(t1))
                .orElseThrow()
                .getFamilyId();

        String payload = json(Map.of("refreshToken", t1));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> logoutFuture = executor.submit(() -> performLogout(accessToken, payload, ready, start));
            Future<Integer> rotateFuture = executor.submit(() -> performRefresh(payload, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int logoutStatus = logoutFuture.get(10, TimeUnit.SECONDS);
            int rotateStatus = rotateFuture.get(10, TimeUnit.SECONDS);
            assertThat(logoutStatus).isEqualTo(204);
            assertThat(rotateStatus).isIn(200, 401);
        }

        List<RefreshToken> familyTokens = refreshTokenRepository.findAllByFamilyId(familyId);
        assertThat(familyTokens).isNotEmpty().allMatch(RefreshToken::isRevoked);
    }

    private int performLogout(String accessToken, String payload, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        start.await(5, TimeUnit.SECONDS);
        return mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private int performRefresh(String payload, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        start.await(5, TimeUnit.SECONDS);
        return mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    private JsonNode readJson(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}

package com.payflow.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.security.RoleName;
import com.payflow.account.service.AccountService;
import com.payflow.account.service.InternalServiceTokenVerifier;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.support.AbstractIntegrationTest;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class AccountAccessAndAdminControlsIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final String WRONG_JWT_SECRET =
            "YW5vdGhlci10ZXN0LW9ubHktand0LXNlY3JldC1rZXktZm9yLXRhbXBlci0yNg==";
    private static final String TEST_INTERNAL_TOKEN = "payflow-test-only-internal-service-token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AccountService accountService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM ledger_entries");
        jdbcTemplate.update("DELETE FROM journal_transactions");
        jdbcTemplate.update("DELETE FROM accounts WHERE account_type NOT LIKE 'SYSTEM_%'");
        jdbcTemplate.update("UPDATE accounts SET status = 'ACTIVE', balance = 0.0000 WHERE account_type LIKE 'SYSTEM_%'");
    }

    @Test
    void ownerReadsOwnAccountsCrossUserGets403AndAdminAuditorCanInspectAll() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();
        UUID noWalletUserId = UUID.randomUUID();

        Account aliceInr = accountService.provisionPersonalWallet(aliceId, "INR").account();
        Account aliceUsd = accountService.provisionPersonalWallet(aliceId, "USD").account();
        Account bobInr = accountService.provisionPersonalWallet(bobId, "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        String aliceToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String bobToken = mintToken(bobId, Set.of(RoleName.ROLE_USER));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String auditorToken = mintToken(auditorId, Set.of(RoleName.ROLE_AUDITOR));
        String noWalletToken = mintToken(noWalletUserId, Set.of(RoleName.ROLE_USER));

        // GET /api/v1/accounts returns only caller's wallets
        mockMvc.perform(get("/api/v1/accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(aliceInr.getId().toString()))
                .andExpect(jsonPath("$[1].id").value(aliceUsd.getId().toString()));

        mockMvc.perform(get("/api/v1/accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + noWalletToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Owner access succeeds
        mockMvc.perform(get("/api/v1/accounts/" + aliceInr.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(aliceInr.getId().toString()))
                .andExpect(jsonPath("$.ownerUserId").value(aliceId.toString()))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Alice requesting Bob's account receives 403
        mockMvc.perform(get("/api/v1/accounts/" + bobInr.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        // Bob requesting Alice's account receives 403
        mockMvc.perform(get("/api/v1/accounts/" + aliceInr.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        // ROLE_MERCHANT requesting Alice's account receives 403
        String merchantToken = mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_MERCHANT));
        mockMvc.perform(get("/api/v1/accounts/" + aliceInr.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        // Regular user cannot inspect platform system accounts
        mockMvc.perform(get("/api/v1/accounts/" + clearing.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ACCESS_DENIED"));

        // AUDITOR and ADMIN can inspect any account including system accounts
        for (String privilegedToken : List.of(adminToken, auditorToken)) {
            for (Account target : List.of(aliceInr, bobInr, clearing)) {
                mockMvc.perform(get("/api/v1/accounts/" + target.getId())
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + privilegedToken))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.id").value(target.getId().toString()))
                        .andExpect(jsonPath("$.accountNumber").value(target.getAccountNumber()));
            }
        }

        // Unknown account ID returns 404
        mockMvc.perform(get("/api/v1/accounts/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_FOUND"));
    }

    @Test
    void rejectsMissingExpiredAndTamperedJwtTokensWith401ProblemDetails() throws Exception {
        UUID aliceId = UUID.randomUUID();
        Account alice = accountService.provisionPersonalWallet(aliceId, "INR").account();
        String expiredToken = mintToken(TEST_JWT_SECRET, aliceId, Set.of(RoleName.ROLE_USER),
                Instant.now().minus(Duration.ofMinutes(20)), Instant.now().minus(Duration.ofMinutes(5)));
        String tamperedToken = mintToken(WRONG_JWT_SECRET, aliceId, Set.of(RoleName.ROLE_USER),
                Instant.now(), Instant.now().plus(Duration.ofMinutes(15)));

        String accountPath = "/api/v1/accounts/" + alice.getId();

        mockMvc.perform(get(accountPath)
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-missing-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(HttpHeaders.WWW_AUTHENTICATE))
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-missing-jwt"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").value("corr-missing-jwt"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.instance").value(accountPath))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/unauthorized"));

        mockMvc.perform(get(accountPath)
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-expired-jwt")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-expired-jwt"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("TOKEN_EXPIRED"))
                .andExpect(jsonPath("$.correlationId").value("corr-expired-jwt"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.instance").value(accountPath))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/token-expired"));

        mockMvc.perform(get(accountPath)
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-invalid-jwt")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "corr-invalid-jwt"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"))
                .andExpect(jsonPath("$.correlationId").value("corr-invalid-jwt"))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.instance").value(accountPath))
                .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/invalid-token"));
    }

    @Test
    void onlyAdminCanFreezeUnfreezeAndCloseAccountsAndSystemAccountsStayImmutable() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID merchantUserId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        Account alice = accountService.provisionPersonalWallet(aliceId, "INR").account();
        Account clearing = accountService.getSystemAccount(AccountType.SYSTEM_CLEARING, "INR");

        String statusUrl = "/api/v1/admin/accounts/" + alice.getId() + "/status";
        String freezeBody = objectMapper.writeValueAsString(Map.of(
                "status", "FROZEN",
                "reason", "Suspicious velocity pattern"
        ));

        // Unauthenticated rejected
        mockMvc.perform(patch(statusUrl)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Non-ADMIN roles rejected (including account owner, merchant, and auditor)
        int actorIdx = 0;
        for (String token : List.of(
                mintToken(aliceId, Set.of(RoleName.ROLE_USER)),
                mintToken(merchantUserId, Set.of(RoleName.ROLE_MERCHANT)),
                mintToken(auditorId, Set.of(RoleName.ROLE_AUDITOR)))) {
            String correlationId = "corr-admin-forbidden-" + (++actorIdx);
            mockMvc.perform(patch(statusUrl)
                            .header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(freezeBody))
                    .andExpect(status().isForbidden())
                    .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"))
                    .andExpect(jsonPath("$.correlationId").value(correlationId))
                    .andExpect(jsonPath("$.timestamp").isNotEmpty())
                    .andExpect(jsonPath("$.instance").value(statusUrl))
                    .andExpect(jsonPath("$.type").value("https://api.payflow.dev/errors/forbidden-operation"));
        }

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM accounts WHERE id = ?", String.class, alice.getId()))
                .isEqualTo("ACTIVE");

        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));

        // ACTIVE -> ACTIVE rejected (409)
        mockMvc.perform(patch(statusUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "ACTIVE"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_ACCOUNT_STATUS_TRANSITION"));

        // ACTIVE -> FROZEN
        mockMvc.perform(patch(statusUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(alice.getId().toString()))
                .andExpect(jsonPath("$.status").value("FROZEN"))
                .andExpect(jsonPath("$.version").value(1));

        // FROZEN -> FROZEN rejected (409)
        mockMvc.perform(patch(statusUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_ACCOUNT_STATUS_TRANSITION"));

        // FROZEN -> ACTIVE (unfreeze)
        mockMvc.perform(patch(statusUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "ACTIVE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.version").value(2));

        // ACTIVE -> CLOSED
        mockMvc.perform(patch(statusUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "CLOSED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.version").value(3));

        // CLOSED -> ACTIVE and CLOSED -> FROZEN rejected (409)
        for (String target : List.of("ACTIVE", "FROZEN")) {
            mockMvc.perform(patch(statusUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("status", target))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.errorCode").value("ACCOUNT_CLOSED"));
        }

        // FROZEN -> CLOSED succeeds on a zero-balance account
        Account secondWallet = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        String secondUrl = "/api/v1/admin/accounts/" + secondWallet.getId() + "/status";
        mockMvc.perform(patch(secondUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"));
        mockMvc.perform(patch(secondUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "CLOSED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM accounts WHERE id = ?", String.class, secondWallet.getId()))
                .isEqualTo("CLOSED");

        // Non-zero balance prevents CLOSED (422) from both ACTIVE and FROZEN, while FROZEN succeeds
        Account fundedWallet = accountService.provisionPersonalWallet(UUID.randomUUID(), "INR").account();
        jdbcTemplate.update("UPDATE accounts SET balance = 250.0000 WHERE id = ?", fundedWallet.getId());
        String fundedUrl = "/api/v1/admin/accounts/" + fundedWallet.getId() + "/status";
        String closeBody = objectMapper.writeValueAsString(Map.of("status", "CLOSED"));

        mockMvc.perform(patch(fundedUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(closeBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NON_ZERO_BALANCE"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM accounts WHERE id = ?", String.class, fundedWallet.getId()))
                .isEqualTo("ACTIVE");

        mockMvc.perform(patch(fundedUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"));

        mockMvc.perform(patch(fundedUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(closeBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NON_ZERO_BALANCE"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM accounts WHERE id = ?", String.class, fundedWallet.getId()))
                .isEqualTo("FROZEN");

        // System account cannot be frozen or closed (422)
        mockMvc.perform(patch("/api/v1/admin/accounts/" + clearing.getId() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("SYSTEM_ACCOUNT_IMMUTABLE_STATUS"));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM accounts WHERE id = ?", String.class, clearing.getId()))
                .isEqualTo("ACTIVE");

        // Unknown account ID returns 404
        mockMvc.perform(patch("/api/v1/admin/accounts/" + UUID.randomUUID() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(freezeBody))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_FOUND"));
    }

    @Test
    void concurrentAdminStatusChangesSerializeWithoutLostUpdate() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Account wallet = accountService.provisionPersonalWallet(ownerId, "INR").account();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<String> freezeFuture = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    accountService.updateAccountStatus(wallet.getId(), adminId, AccountStatus.FROZEN, null);
                    return "FROZEN_APPLIED";
                } catch (InvalidStateTransitionException ex) {
                    return ex.getErrorCode();
                }
            });
            Future<AccountStatus> closeFuture = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return accountService.updateAccountStatus(wallet.getId(), adminId, AccountStatus.CLOSED, null)
                        .getStatus();
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            String freezeOutcome = freezeFuture.get(10, TimeUnit.SECONDS);
            AccountStatus closeOutcome = closeFuture.get(10, TimeUnit.SECONDS);

            // Close always wins as terminal state: either freeze ran first (FROZEN_APPLIED) or close ran first (ACCOUNT_CLOSED)
            assertThat(closeOutcome).isEqualTo(AccountStatus.CLOSED);
            assertThat(freezeOutcome).isIn("FROZEN_APPLIED", "ACCOUNT_CLOSED");
        }

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM accounts WHERE id = ?", String.class, wallet.getId()))
                .isEqualTo("CLOSED");
    }

    @Test
    void internalProvisioningEndpointRemainsProtectedSolelyByInternalToken() throws Exception {
        UUID ownerId = UUID.randomUUID();
        String body = """
                {"ownerUserId":"%s","currency":"INR"}
                """.formatted(ownerId);
        String adminJwt = mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN));

        // Valid JWT alone must NOT unlock /internal/**
        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        // Valid internal token alone (without JWT) succeeds
        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(ownerId.toString()));

        // Valid internal token succeeds even when an invalid/expired Bearer JWT is also attached
        UUID secondOwnerId = UUID.randomUUID();
        String secondBody = """
                {"ownerUserId":"%s","currency":"INR"}
                """.formatted(secondOwnerId);
        mockMvc.perform(post("/internal/v1/accounts/personal")
                        .header(InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(secondBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerUserId").value(secondOwnerId.toString()));
    }

    @Test
    void adminListAccountsSupportsSearchFiltersPaginationCapAndEnforcesRbac() throws Exception {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID auditorId = UUID.randomUUID();

        Account aliceInr = accountService.provisionPersonalWallet(aliceId, "INR").account();
        Account bobInr = accountService.provisionPersonalWallet(bobId, "INR").account();
        accountService.updateAccountStatus(bobInr.getId(), adminId, AccountStatus.FROZEN, "Review");

        String userToken = mintToken(aliceId, Set.of(RoleName.ROLE_USER));
        String adminToken = mintToken(adminId, Set.of(RoleName.ROLE_ADMIN));
        String auditorToken = mintToken(auditorId, Set.of(RoleName.ROLE_AUDITOR));

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/admin/accounts"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Regular user -> 403
        mockMvc.perform(get("/api/v1/admin/accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // Size capped at 100
        mockMvc.perform(get("/api/v1/admin/accounts?page=0&size=250")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.content").isArray());

        // Search by partial account number substring
        String suffix = aliceInr.getAccountNumber().substring(aliceInr.getAccountNumber().length() - 6).toLowerCase();
        mockMvc.perform(get("/api/v1/admin/accounts?query=" + suffix)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(aliceInr.getId().toString()));

        // SQL LIKE wildcards (% and _) must be treated literally, never matching unrelated accounts
        mockMvc.perform(get("/api/v1/admin/accounts?query=%25")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/v1/admin/accounts?query=_")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Search by exact owner UUID
        mockMvc.perform(get("/api/v1/admin/accounts?query=" + bobId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(bobInr.getId().toString()));

        // Filter by status and accountType
        mockMvc.perform(get("/api/v1/admin/accounts?status=FROZEN&accountType=PERSONAL")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(bobInr.getId().toString()));

        // Invalid pagination bounds -> 400
        mockMvc.perform(get("/api/v1/admin/accounts?page=-1&size=10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/admin/accounts?page=0&size=0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
    }

    private static String mintToken(UUID userId, Set<RoleName> roles) {
        Instant now = Instant.now();
        return mintToken(TEST_JWT_SECRET, userId, roles, now, now.plus(Duration.ofMinutes(15)));
    }

    private static String mintToken(
            String base64Secret,
            UUID userId,
            Set<RoleName> roles,
            Instant issuedAt,
            Instant expiresAt
    ) {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(base64Secret));
        return Jwts.builder()
                .issuer("payflow-enterprise")
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .claim("roles", roles.stream().map(Enum::name).toList())
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }
}

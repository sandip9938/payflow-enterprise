package com.payflow.kyc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.identity.domain.RoleName;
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
class AdminKycFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM kyc_profiles");
        jdbcTemplate.update("DELETE FROM refresh_tokens");
        jdbcTemplate.update("DELETE FROM user_roles");
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void rbacMatrixBlocksUnauthenticatedUserMerchantAndAuditorFromDecidingKyc() throws Exception {
        TestUser applicant = registerUser("applicant@payflow.dev");
        String kycId = submitKyc(applicant.accessToken(), "PASSPORT", "P-1122-3344");

        TestUser otherUser = registerUser("other.user@payflow.dev");
        TestUser merchant = registerUserWithRole("merchant@payflow.dev", RoleName.ROLE_MERCHANT, false);
        TestUser auditor = registerUserWithRole("auditor@payflow.dev", RoleName.ROLE_AUDITOR, false);

        String url = "/api/v1/admin/kyc/" + kycId + "/decision";
        String body = json(Map.of("decision", "APPROVED"));

        mockMvc.perform(patch(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        for (TestUser actor : List.of(applicant, otherUser, merchant, auditor)) {
            mockMvc.perform(patch(url)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + actor.accessToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, tier, verified_by, verified_at FROM kyc_profiles WHERE id = ?",
                UUID.fromString(kycId));
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("tier")).isEqualTo("TIER_0");
        assertThat(row.get("verified_by")).isNull();
        assertThat(row.get("verified_at")).isNull();
    }

    @Test
    void adminApprovalUpgradesTierRecordsVerifierAndBlocksRedecision() throws Exception {
        TestUser applicant = registerUser("approve.me@payflow.dev");
        TestUser admin = registerUserWithRole("admin.approver@payflow.dev", RoleName.ROLE_ADMIN, false);
        String kycId = submitKyc(applicant.accessToken(), "NATIONAL_ID", "1234-5678-9012");

        // Omitting tier defaults approval to TIER_1
        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "APPROVED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(kycId))
                .andExpect(jsonPath("$.userId").value(applicant.userId()))
                .andExpect(jsonPath("$.tier").value("TIER_1"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.verifiedBy").value(admin.userId()))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty())
                .andExpect(jsonPath("$.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(25000.0))
                .andExpect(jsonPath("$.limits.maxDailyTransfer").value(100000.0));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, tier, verified_by, verified_at, rejection_reason FROM kyc_profiles WHERE id = ?",
                UUID.fromString(kycId));
        assertThat(row.get("status")).isEqualTo("APPROVED");
        assertThat(row.get("tier")).isEqualTo("TIER_1");
        assertThat(row.get("verified_by")).isEqualTo(UUID.fromString(admin.userId()));
        assertThat(row.get("verified_at")).isNotNull();
        assertThat(row.get("rejection_reason")).isNull();

        // User view reflects upgraded TIER_1 limits
        mockMvc.perform(get("/api/v1/kyc/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + applicant.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("TIER_1"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(25000.0));

        // Re-deciding an APPROVED profile returns 409 Conflict
        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "decision", "REJECTED",
                                "rejectionReason", "Attempting illegal re-decision"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("KYC_ALREADY_FINALIZED"));

        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "decision", "APPROVED",
                                "tier", "TIER_2"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("KYC_ALREADY_FINALIZED"));
    }

    @Test
    void adminRejectionRequiresReasonBlocksRedecisionAndAllowsResubmitThenTier2Approval() throws Exception {
        TestUser applicant = registerUser("reject.then.approve@payflow.dev");
        TestUser admin = registerUserWithRole("admin.reviewer@payflow.dev", RoleName.ROLE_ADMIN, false);
        String kycId = submitKyc(applicant.accessToken(), "DRIVERS_LICENSE", "DL-5566-7788");

        // Rejecting without reason or with blank reason returns 400
        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "REJECTED"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rejectionReason")));

        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "REJECTED", "rejectionReason", "   "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("rejectionReason")));

        // Valid rejection preserves TIER_0 and stores trimmed reason + verifier metadata
        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "decision", "REJECTED",
                                "rejectionReason", "  Document photo is illegible  "
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.tier").value("TIER_0"))
                .andExpect(jsonPath("$.verifiedBy").value(admin.userId()))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty())
                .andExpect(jsonPath("$.rejectionReason").value("Document photo is illegible"));

        // Re-deciding finalized REJECTED profile returns 409 Conflict
        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "APPROVED", "tier", "TIER_1"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("KYC_ALREADY_FINALIZED"));

        // User resubmits and admin approves to TIER_2
        submitKyc(applicant.accessToken(), "PASSPORT", "P-9988-7766");
        mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "APPROVED", "tier", "TIER_2"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.tier").value("TIER_2"))
                .andExpect(jsonPath("$.verifiedBy").value(admin.userId()))
                .andExpect(jsonPath("$.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(200000.0));
    }

    @Test
    void unknownProfileReturns404AndSelfReviewReturns403() throws Exception {
        TestUser admin = registerUserWithRole("admin.self@payflow.dev", RoleName.ROLE_ADMIN, false);

        mockMvc.perform(patch("/api/v1/admin/kyc/" + UUID.randomUUID() + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "APPROVED"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("KYC_PROFILE_NOT_FOUND"));

        // Dual-role user (ROLE_USER + ROLE_ADMIN) cannot approve their own KYC submission
        TestUser dualRole = registerUserWithRole("dual.role@payflow.dev", RoleName.ROLE_ADMIN, true);
        String ownKycId = submitKyc(dualRole.accessToken(), "PASSPORT", "P-0001-2222");

        mockMvc.perform(patch("/api/v1/admin/kyc/" + ownKycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + dualRole.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "APPROVED"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("KYC_SELF_REVIEW_FORBIDDEN"));
    }

    @Test
    void concurrentAdminDecisionsAllowOnlyOneSuccessAndReturn409ForSecond() throws Exception {
        TestUser applicant = registerUser("race.applicant@payflow.dev");
        TestUser adminOne = registerUserWithRole("admin.one@payflow.dev", RoleName.ROLE_ADMIN, false);
        TestUser adminTwo = registerUserWithRole("admin.two@payflow.dev", RoleName.ROLE_ADMIN, false);
        String kycId = submitKyc(applicant.accessToken(), "NATIONAL_ID", "4455-6677-8899");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> approveFuture = executor.submit(() -> decideConcurrently(
                    adminOne.accessToken(),
                    kycId,
                    Map.of("decision", "APPROVED", "tier", "TIER_1"),
                    ready,
                    start));
            Future<Integer> rejectFuture = executor.submit(() -> decideConcurrently(
                    adminTwo.accessToken(),
                    kycId,
                    Map.of("decision", "REJECTED", "rejectionReason", "Blurry scan"),
                    ready,
                    start));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(
                    approveFuture.get(15, TimeUnit.SECONDS),
                    rejectFuture.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            executor.shutdownNow();
        }

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, tier, verified_by, verified_at, rejection_reason FROM kyc_profiles WHERE id = ?",
                UUID.fromString(kycId));
        String finalStatus = (String) row.get("status");
        assertThat(finalStatus).isIn("APPROVED", "REJECTED");
        assertThat(row.get("verified_at")).isNotNull();
        if ("APPROVED".equals(finalStatus)) {
            assertThat(row.get("tier")).isEqualTo("TIER_1");
            assertThat(row.get("verified_by")).isEqualTo(UUID.fromString(adminOne.userId()));
            assertThat(row.get("rejection_reason")).isNull();
        } else {
            assertThat(row.get("tier")).isEqualTo("TIER_0");
            assertThat(row.get("verified_by")).isEqualTo(UUID.fromString(adminTwo.userId()));
            assertThat(row.get("rejection_reason")).isEqualTo("Blurry scan");
        }
    }

    @Test
    void listKycProfilesEnforcesRbacFiltersByStatusCapsSizeAndMasksDocumentNumber() throws Exception {
        TestUser pendingUser = registerUser("list.pending@payflow.dev");
        TestUser approvedUser = registerUser("list.approved@payflow.dev");
        TestUser admin = registerUserWithRole("list.admin@payflow.dev", RoleName.ROLE_ADMIN, false);
        TestUser auditor = registerUserWithRole("list.auditor@payflow.dev", RoleName.ROLE_AUDITOR, false);

        String pendingId = submitKyc(pendingUser.accessToken(), "PASSPORT", "P-9876-5432");
        String approvedId = submitKyc(approvedUser.accessToken(), "NATIONAL_ID", "1122-3344-5566");

        mockMvc.perform(patch("/api/v1/admin/kyc/" + approvedId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("decision", "APPROVED", "tier", "TIER_1"))))
                .andExpect(status().isOk());

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/admin/kyc"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Regular USER -> 403
        mockMvc.perform(get("/api/v1/admin/kyc")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + pendingUser.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // ADMIN sees both records with masked documentLast4 only
        MvcResult allRes = mockMvc.perform(get("/api/v1/admin/kyc?page=0&size=250")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.size").value(100))
                .andReturn();
        String allBody = allRes.getResponse().getContentAsString();
        assertThat(allBody).doesNotContain("P-9876-5432").doesNotContain("1122-3344-5566");

        // AUDITOR can filter by PENDING status
        mockMvc.perform(get("/api/v1/admin/kyc?status=PENDING&page=0&size=20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditor.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(pendingId))
                .andExpect(jsonPath("$.content[0].status").value("PENDING"))
                .andExpect(jsonPath("$.content[0].documentType").value("PASSPORT"))
                .andExpect(jsonPath("$.content[0].documentLast4").value("5432"));

        // Invalid pagination bounds -> 400
        mockMvc.perform(get("/api/v1/admin/kyc?page=-1&size=10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/admin/kyc?page=0&size=0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.accessToken()))
                .andExpect(status().isBadRequest());
    }

    private int decideConcurrently(
            String accessToken,
            String kycId,
            Map<String, Object> payload,
            CountDownLatch ready,
            CountDownLatch start
    ) throws Exception {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return mockMvc.perform(patch("/api/v1/admin/kyc/" + kycId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(payload)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private String submitKyc(String accessToken, String documentType, String documentNumber) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", documentType,
                                "documentNumber", documentNumber
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private TestUser registerUser(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", email,
                                "password", "StrongP@ssword123!",
                                "fullName", "KYC Test User"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return new TestUser(
                root.get("user").get("id").asText(),
                root.get("accessToken").asText()
        );
    }

    private TestUser registerUserWithRole(String email, RoleName additionalRole, boolean keepUserRole) throws Exception {
        TestUser registered = registerUser(email);
        jdbcTemplate.update(
                """
                INSERT INTO user_roles (user_id, role_id)
                SELECT ?, id FROM roles WHERE name = ?
                ON CONFLICT DO NOTHING
                """,
                UUID.fromString(registered.userId()),
                additionalRole.name());

        if (!keepUserRole) {
            jdbcTemplate.update(
                    """
                    DELETE FROM user_roles
                    WHERE user_id = ? AND role_id = (SELECT id FROM roles WHERE name = 'ROLE_USER')
                    """,
                    UUID.fromString(registered.userId()));
        }

        // Re-login so the freshly minted JWT carries the updated roles
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", email,
                                "password", "StrongP@ssword123!"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        return new TestUser(
                root.get("user").get("id").asText(),
                root.get("accessToken").asText()
        );
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    private record TestUser(String userId, String accessToken) {
    }
}

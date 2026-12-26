package com.payflow.kyc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class KycFlowIntegrationTest extends AbstractIntegrationTest {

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
        jdbcTemplate.update("DELETE FROM users");
    }

    @Test
    void flywayV3CreatesKycProfilesTableWithStrictConstraints() throws Exception {
        Boolean applied = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '3'",
                Boolean.class);
        assertThat(applied).isTrue();

        RegisteredUser user = registerUser("constraints@payflow.dev");
        UUID userId = UUID.fromString(user.userId());

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO kyc_profiles (user_id, tier, status, document_type, document_last4)
                VALUES (?, 'TIER_9', 'PENDING', 'PASSPORT', '1234')
                """,
                userId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO kyc_profiles (user_id, tier, status, document_type, document_last4)
                VALUES (?, 'TIER_0', 'PENDING', 'PASSPORT', '12345')
                """,
                userId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO kyc_profiles (user_id, tier, status, document_type, document_last4)
                VALUES (?, 'TIER_0', 'PENDING', 'PASSPORT', 'ab12')
                """,
                userId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO kyc_profiles (user_id, tier, status, document_type, document_last4, verified_at)
                VALUES (?, 'TIER_0', 'REJECTED', 'PASSPORT', '1234', NOW())
                """,
                userId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                """
                INSERT INTO kyc_profiles (user_id, tier, status, document_type, document_last4, verified_at)
                VALUES (?, 'TIER_0', 'PENDING', 'PASSPORT', '1234', NOW())
                """,
                userId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void fullKycSubmissionValidationDuplicateConflictAndResubmissionFlow() throws Exception {
        RegisteredUser user = registerUser("kyc.user@payflow.dev");
        String fullDocumentNumber = "IND-9988-7766-4321";

        // 1. Unverified user defaults to TIER_0 limits before submitting KYC
        mockMvc.perform(get("/api/v1/kyc/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.userId").value(user.userId()))
                .andExpect(jsonPath("$.tier").value("TIER_0"))
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(1000.0))
                .andExpect(jsonPath("$.limits.maxDailyTransfer").value(2000.0))
                .andExpect(jsonPath("$.limits.maxSingleDeposit").value(5000.0));

        // 2. Invalid submission returns 400 ProblemDetail without echoing raw document number
        String invalidDoc = "BAD!!ID";
        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("documentNumber", invalidDoc))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("documentType")))
                .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("documentNumber")))
                .andExpect(content().string(not(containsString(invalidDoc))));

        // 3. Valid submission saves PENDING with only last 4 digits
        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", "NATIONAL_ID",
                                "documentNumber", fullDocumentNumber
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(user.userId()))
                .andExpect(jsonPath("$.tier").value("TIER_0"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.documentType").value("NATIONAL_ID"))
                .andExpect(jsonPath("$.documentLast4").value("4321"))
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(1000.0))
                .andExpect(content().string(not(containsString(fullDocumentNumber))));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT tier, status, document_type, document_last4 FROM kyc_profiles WHERE user_id = ?",
                UUID.fromString(user.userId()));
        assertThat(row.get("tier")).isEqualTo("TIER_0");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("document_type")).isEqualTo("NATIONAL_ID");
        assertThat(row.get("document_last4")).isEqualTo("4321");

        // 4. Duplicate pending submission returns 409 Conflict
        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", "PASSPORT",
                                "documentNumber", "P9876543"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errorCode").value("KYC_SUBMISSION_PENDING"));

        // 5. /kyc/me reflects persisted PENDING profile with TIER_0 limits
        mockMvc.perform(get("/api/v1/kyc/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("TIER_0"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.documentLast4").value("4321"))
                .andExpect(jsonPath("$.limits.maxDailyTransfer").value(2000.0));

        // 6. Rejected profile can be resubmitted cleanly back to PENDING
        jdbcTemplate.update(
                """
                UPDATE kyc_profiles
                SET status = 'REJECTED', verified_at = NOW(), rejection_reason = 'Document expired'
                WHERE user_id = ?
                """,
                UUID.fromString(user.userId()));

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", "PASSPORT",
                                "documentNumber", "P-1122-9876"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.documentType").value("PASSPORT"))
                .andExpect(jsonPath("$.documentLast4").value("9876"))
                .andExpect(jsonPath("$.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist());

        // 7. Approved TIER_1 profile returns TIER_1 limits and blocks resubmission with 409
        jdbcTemplate.update(
                """
                UPDATE kyc_profiles
                SET status = 'APPROVED', tier = 'TIER_1', verified_at = NOW(), rejection_reason = NULL
                WHERE user_id = ?
                """,
                UUID.fromString(user.userId()));

        mockMvc.perform(get("/api/v1/kyc/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tier").value("TIER_1"))
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.limits.maxSingleTransaction").value(25000.0))
                .andExpect(jsonPath("$.limits.maxDailyTransfer").value(100000.0))
                .andExpect(jsonPath("$.limits.maxSingleDeposit").value(100000.0));

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", "TAX_ID",
                                "documentNumber", "ABCDE1234F"
                        ))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("KYC_ALREADY_APPROVED"));
    }

    @Test
    void concurrentResubmissionOfRejectedProfileAllowsOnlyOneSuccessAndReturns409() throws Exception {
        RegisteredUser user = registerUser("kyc.concurrent@payflow.dev");
        UUID userId = UUID.fromString(user.userId());

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", "PASSPORT",
                                "documentNumber", "P1234567"
                        ))))
                .andExpect(status().isCreated());

        jdbcTemplate.update(
                """
                UPDATE kyc_profiles
                SET status = 'REJECTED', verified_at = NOW(), rejection_reason = 'Blurry image'
                WHERE user_id = ?
                """,
                userId);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = executor.submit(() -> submitConcurrently(
                    user.accessToken(), "NATIONAL_ID", "1111-2222-3333", ready, start));
            Future<Integer> second = executor.submit(() -> submitConcurrently(
                    user.accessToken(), "DRIVERS_LICENSE", "DL-4444-5555", ready, start));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(
                    first.get(15, TimeUnit.SECONDS),
                    second.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            executor.shutdownNow();
        }

        String persistedStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM kyc_profiles WHERE user_id = ?",
                String.class,
                userId);
        assertThat(persistedStatus).isEqualTo("PENDING");
    }

    @Test
    void kycEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/kyc/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(post("/api/v1/kyc/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", "PASSPORT",
                                "documentNumber", "P1234567"
                        ))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    private int submitConcurrently(
            String accessToken,
            String documentType,
            String documentNumber,
            CountDownLatch ready,
            CountDownLatch start
    ) throws Exception {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return mockMvc.perform(post("/api/v1/kyc/submissions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "documentType", documentType,
                                "documentNumber", documentNumber
                        ))))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private RegisteredUser registerUser(String email) throws Exception {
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
        return new RegisteredUser(
                root.get("user").get("id").asText(),
                root.get("accessToken").asText()
        );
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    private record RegisteredUser(String userId, String accessToken) {
    }
}

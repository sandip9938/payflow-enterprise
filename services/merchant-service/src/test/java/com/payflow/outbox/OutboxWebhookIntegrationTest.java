package com.payflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.util.HashUtils;
import com.payflow.merchant.config.InternalMerchantWebMvcConfig;
import com.payflow.merchant.integration.HttpPaymentOrchestrationClient;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.integration.MerchantWalletClient.AccountSnapshot;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingPayload;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingResponse;
import com.payflow.merchant.security.RoleName;
import com.payflow.merchant.service.WebhookService;
import com.payflow.outbox.config.OutboxProperties;
import com.payflow.outbox.domain.OutboxEvent;
import com.payflow.outbox.repository.OutboxEventRepository;
import com.payflow.outbox.service.OutboxDispatcher;
import com.payflow.outbox.service.WebhookSignatureService;
import com.payflow.support.AbstractIntegrationTest;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfigureMockMvc
class OutboxWebhookIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";
    private static final String TEST_INTERNAL_TOKEN = "payflow-test-only-internal-service-token";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OutboxDispatcher outboxDispatcher;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxProperties outboxProperties;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private WebhookSignatureService signatureService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private MerchantWalletClient walletClient;

    @MockitoBean
    private IdentityRoleClient identityRoleClient;

    private HttpServer server;
    private int serverPort;
    private final AtomicInteger responseStatus = new AtomicInteger(200);
    private final AtomicInteger hitCount = new AtomicInteger(0);
    private final AtomicReference<String> receivedBody = new AtomicReference<>();
    private final AtomicReference<String> receivedSignature = new AtomicReference<>();
    private final AtomicReference<String> receivedEventType = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        responseStatus.set(200);
        hitCount.set(0);
        receivedBody.set(null);
        receivedSignature.set(null);
        receivedEventType.set(null);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/webhook", exchange -> {
            hitCount.incrementAndGet();
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            receivedBody.set(new String(bodyBytes, StandardCharsets.UTF_8));
            receivedSignature.set(exchange.getRequestHeaders().getFirst(WebhookSignatureService.SIGNATURE_HEADER));
            receivedEventType.set(exchange.getRequestHeaders().getFirst(OutboxDispatcher.EVENT_TYPE_HEADER));
            int status = responseStatus.get();
            byte[] resp = (status == 200 ? "ok" : "boom").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        serverPort = server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        jdbcTemplate.update("DELETE FROM webhook_deliveries");
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM settlement_payouts");
        jdbcTemplate.update("DELETE FROM webhook_endpoints");
        jdbcTemplate.update("DELETE FROM merchant_api_keys");
        jdbcTemplate.update("DELETE FROM merchants");
    }

    @Test
    void deliversCommittedEventWithVerifiableHmacSignatureAndRedactsSecretOnList() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID settlementSystemId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);
        when(walletClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-M", ownerId, UUID.randomUUID(), "MERCHANT", "INR",
                new BigDecimal("1000.0000"), "ACTIVE", 0L, now));
        when(walletClient.getSystemAccount("SYSTEM_SETTLEMENT", "INR")).thenReturn(new AccountSnapshot(
                settlementSystemId, "PFW-S", null, null, "SYSTEM_SETTLEMENT", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload p = inv.getArgument(0);
            return new JournalPostingResponse(UUID.randomUUID(), p.referenceCode(), p.txType(), p.currency(), now);
        });

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_MERCHANT));

        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessName\":\"Hook Cafe\",\"businessCategory\":\"FOOD\",\"defaultCurrency\":\"INR\"}"))
                .andExpect(status().isCreated());

        // Reject invalid URL scheme
        mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"javascript:alert(1)\",\"events\":[\"SETTLEMENT_REQUESTED\"]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_WEBHOOK_URL"));

        // Register webhook endpoint -> returns signingSecret once
        String webhookUrl = "http://127.0.0.1:" + serverPort + "/webhook";
        MvcResult reg = mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + webhookUrl + "\",\"events\":[\"SETTLEMENT_REQUESTED\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.signingSecret").isNotEmpty())
                .andReturn();
        JsonNode regJson = objectMapper.readTree(reg.getResponse().getContentAsString());
        String signingSecret = regJson.get("signingSecret").asText();

        // Listing webhooks never leaks signingSecret
        MvcResult list = mockMvc.perform(get("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(list.getResponse().getContentAsString()).doesNotContain(signingSecret);

        // Trigger settlement -> enqueues SETTLEMENT_REQUESTED inside DB TX
        mockMvc.perform(post("/api/v1/merchants/me/settlements")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "stl-wh-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated());

        // Dispatch pending outbox batch to JDK HttpServer
        int dispatched = outboxDispatcher.dispatchPendingBatch();
        assertThat(dispatched).isEqualTo(1);
        assertThat(hitCount.get()).isEqualTo(1);
        assertThat(receivedEventType.get()).isEqualTo("SETTLEMENT_REQUESTED");

        // Verify HMAC-SHA256 signature header t=<unix>,v1=<hex>
        String sigHeader = receivedSignature.get();
        assertThat(sigHeader).matches("^t=\\d+,v1=[0-9a-f]{64}$");
        String[] parts = sigHeader.split(",");
        long unixTs = Long.parseLong(parts[0].substring(2));
        String presentedHex = parts[1].substring(3);
        String expectedHex = signatureService.computeHmacSha256Hex(
                signingSecret, unixTs + "." + receivedBody.get());
        assertThat(HashUtils.constantTimeEquals(expectedHex, presentedHex)).isTrue();

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM outbox_events", String.class))
                .isEqualTo("PUBLISHED");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM webhook_deliveries", String.class))
                .isEqualTo("DELIVERED");
        assertThat(jdbcTemplate.queryForObject("SELECT http_status FROM webhook_deliveries", Integer.class))
                .isEqualTo(200);
    }

    @Test
    void failingEndpointRetriesWithBackoffAndDeadLettersAfterMaxAttempts() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID settlementSystemId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);
        when(walletClient.getAccount(merchantWalletId)).thenReturn(new AccountSnapshot(
                merchantWalletId, "PFW-M", ownerId, UUID.randomUUID(), "MERCHANT", "INR",
                new BigDecimal("1000.0000"), "ACTIVE", 0L, now));
        when(walletClient.getSystemAccount("SYSTEM_SETTLEMENT", "INR")).thenReturn(new AccountSnapshot(
                settlementSystemId, "PFW-S", null, null, "SYSTEM_SETTLEMENT", "INR",
                BigDecimal.ZERO, "ACTIVE", 0L, now));
        when(walletClient.postJournal(any(JournalPostingPayload.class))).thenAnswer(inv -> {
            JournalPostingPayload p = inv.getArgument(0);
            return new JournalPostingResponse(UUID.randomUUID(), p.referenceCode(), p.txType(), p.currency(), now);
        });

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_MERCHANT));

        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessName\":\"Retry Cafe\",\"businessCategory\":\"FOOD\",\"defaultCurrency\":\"INR\"}"))
                .andExpect(status().isCreated());

        String webhookUrl = "http://127.0.0.1:" + serverPort + "/webhook";
        mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + webhookUrl + "\",\"events\":[\"SETTLEMENT_REQUESTED\"]}"))
                .andExpect(status().isCreated());

        responseStatus.set(500);

        mockMvc.perform(post("/api/v1/merchants/me/settlements")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .header(HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, "stl-wh-fail")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100.00,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated());

        // Attempts 1..4 keep status PENDING with exponentially growing backoff next_attempt_at
        Duration previousDelay = Duration.ZERO;
        for (int attempt = 1; attempt <= 4; attempt++) {
            Instant before = Instant.now();
            assertThat(outboxDispatcher.dispatchPendingBatch()).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT attempts FROM outbox_events", Integer.class))
                    .isEqualTo(attempt);
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM outbox_events", String.class))
                    .isEqualTo("PENDING");
            Timestamp nextAttempt = jdbcTemplate.queryForObject(
                    "SELECT next_attempt_at FROM outbox_events", Timestamp.class);
            assertThat(nextAttempt.toInstant()).isAfter(before);
            Duration delay = Duration.between(before, nextAttempt.toInstant());
            if (attempt > 1) {
                assertThat(delay).isGreaterThan(previousDelay);
            }
            previousDelay = delay;
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT http_status FROM webhook_deliveries WHERE attempt_number = ?", Integer.class, attempt))
                    .isEqualTo(500);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT response_snippet FROM webhook_deliveries WHERE attempt_number = ?", String.class, attempt))
                    .isEqualTo("boom");
            // Advance clock logically by pulling next_attempt_at into the past
            jdbcTemplate.update("UPDATE outbox_events SET next_attempt_at = ?",
                    Timestamp.from(Instant.now().minusSeconds(1)));
        }

        // Attempt 5 dead-letters to FAILED_PERMANENT
        assertThat(outboxDispatcher.dispatchPendingBatch()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT attempts FROM outbox_events", Integer.class))
                .isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM outbox_events", String.class))
                .isEqualTo("FAILED_PERMANENT");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM webhook_deliveries WHERE status = 'FAILED'", Integer.class))
                .isEqualTo(5);

        // Subsequent poll skips FAILED_PERMANENT
        assertThat(outboxDispatcher.dispatchPendingBatch()).isZero();
        assertThat(hitCount.get()).isEqualTo(5);
    }

    @Test
    void claimingEventAdvancesLeaseSoOverlappingPollSkipsInFlightRow() {
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    id, aggregate_type, aggregate_id, event_type, payload,
                    status, attempts, next_attempt_at, created_at
                ) VALUES (?, 'PAYMENT', ?, 'PAYMENT_SUCCEEDED', CAST(? AS jsonb), 'PENDING', 0, ?, ?)
                """,
                eventId, UUID.randomUUID(), "{\"merchantId\":\"" + UUID.randomUUID() + "\"}",
                Timestamp.from(now.minusSeconds(1)), Timestamp.from(now.minusSeconds(1)));

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            List<OutboxEvent> claimed = outboxEventRepository.claimDueEvents(now, 10);
            assertThat(claimed).hasSize(1);
            claimed.getFirst().markProcessing(now.plus(outboxProperties.processingLease()));
            outboxEventRepository.saveAllAndFlush(claimed);
        });

        String status = jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_events WHERE id = ?", String.class, eventId);
        Timestamp nextAttempt = jdbcTemplate.queryForObject(
                "SELECT next_attempt_at FROM outbox_events WHERE id = ?", Timestamp.class, eventId);
        assertThat(status).isEqualTo("PROCESSING");
        assertThat(nextAttempt.toInstant()).isAfter(now);

        // Overlapping poll while lease is active must skip the PROCESSING event
        assertThat(outboxDispatcher.dispatchPendingBatch()).isZero();
        assertThat(hitCount.get()).isZero();
    }

    @Test
    void skipsDisabledAndUnsubscribedWebhookEndpoints() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        Instant now = Instant.now();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_MERCHANT));

        MvcResult merchantRes = mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessName\":\"Filter Cafe\",\"businessCategory\":\"FOOD\",\"defaultCurrency\":\"INR\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID merchantId = UUID.fromString(
                objectMapper.readTree(merchantRes.getResponse().getContentAsString()).get("id").asText());

        String webhookUrl = "http://127.0.0.1:" + serverPort + "/webhook";
        // Endpoint subscribed to a different event type
        mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + webhookUrl + "\",\"events\":[\"OTHER_EVENT\"]}"))
                .andExpect(status().isCreated());

        // Endpoint subscribed to SETTLEMENT_REQUESTED but DISABLED
        MvcResult disabledReg = mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + webhookUrl + "\",\"events\":[\"SETTLEMENT_REQUESTED\"]}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID disabledId = UUID.fromString(
                objectMapper.readTree(disabledReg.getResponse().getContentAsString()).get("id").asText());
        jdbcTemplate.update("UPDATE webhook_endpoints SET status = 'DISABLED' WHERE id = ?", disabledId);

        jdbcTemplate.update(
                """
                INSERT INTO outbox_events (
                    id, aggregate_type, aggregate_id, event_type, payload,
                    status, attempts, next_attempt_at, created_at
                ) VALUES (?, 'SETTLEMENT', ?, 'SETTLEMENT_REQUESTED', CAST(? AS jsonb), 'PENDING', 0, ?, ?)
                """,
                UUID.randomUUID(), UUID.randomUUID(), "{\"merchantId\":\"" + merchantId + "\"}",
                Timestamp.from(now.minusSeconds(1)), Timestamp.from(now.minusSeconds(1)));

        assertThat(outboxDispatcher.dispatchPendingBatch()).isEqualTo(1);
        assertThat(hitCount.get()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM outbox_events", String.class))
                .isEqualTo("PUBLISHED");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM webhook_deliveries", Integer.class))
                .isZero();
    }

    @Test
    void webhookEndpointsEnforceMerchantRole() throws Exception {
        UUID userId = UUID.randomUUID();
        String body = "{\"url\":\"https://merchant.example/webhook\",\"events\":[\"PAYMENT_SUCCEEDED\"]}";

        for (RoleName role : List.of(RoleName.ROLE_USER, RoleName.ROLE_ADMIN, RoleName.ROLE_AUDITOR)) {
            String token = mintToken(userId, Set.of(role));
            mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

            mockMvc.perform(get("/api/v1/merchants/me/webhooks")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        }
    }

    @Test
    void webhookUrlValidatorEnforcesHttpsAndBlocksSsrfHostsWhenInsecureHttpDisabled() {
        List<String> rejected = List.of(
                "http://example.com/hook",
                "https://127.0.0.1/hook",
                "https://169.254.169.254/latest",
                "https://localhost/hook",
                "https://10.0.0.1/hook",
                "https://192.168.1.10/hook",
                "https://[::1]/hook"
        );
        for (String badUrl : rejected) {
            assertThatThrownBy(() -> WebhookService.validateWebhookUrl(badUrl, false))
                    .isInstanceOf(BusinessRuleException.class)
                    .extracting("errorCode")
                    .isEqualTo("INVALID_WEBHOOK_URL");
        }
        assertThat(WebhookService.validateWebhookUrl("https://merchant.example/webhook", false))
                .isEqualTo("https://merchant.example/webhook");
    }

    @Test
    void internalOutboxIngestionRequiresInternalTokenAndIsIdempotent() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        UUID merchantId = UUID.randomUUID();
        String body = """
                {
                  "id": "%s",
                  "aggregateType": "PAYMENT",
                  "aggregateId": "%s",
                  "eventType": "PAYMENT_SUCCEEDED",
                  "payload": {"merchantId": "%s", "amount": 100.00},
                  "createdAt": "2027-01-01T00:00:00Z"
                }
                """.formatted(eventId, aggregateId, merchantId);

        // Missing token -> 401 INTERNAL_UNAUTHORIZED
        mockMvc.perform(post("/internal/v1/outbox/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        // Invalid token -> 401 INTERNAL_UNAUTHORIZED
        mockMvc.perform(post("/internal/v1/outbox/events")
                        .header(InternalMerchantWebMvcConfig.INTERNAL_TOKEN_HEADER, "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_UNAUTHORIZED"));

        // First valid call -> 202 Accepted
        mockMvc.perform(post("/internal/v1/outbox/events")
                        .header(InternalMerchantWebMvcConfig.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.duplicate").value(false));

        // Duplicate id -> 200 OK idempotent no-op, row count remains 1
        mockMvc.perform(post("/internal/v1/outbox/events")
                        .header(InternalMerchantWebMvcConfig.INTERNAL_TOKEN_HEADER, TEST_INTERNAL_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(eventId.toString()))
                .andExpect(jsonPath("$.duplicate").value(true));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE id = ?", Integer.class, eventId))
                .isEqualTo(1);
    }

    @Test
    void testPingEnqueuesDirectDeliveryAndDeliveryLogFiltersAndMasksSignature() throws Exception {
        UUID ownerId = UUID.randomUUID();
        UUID otherOwnerId = UUID.randomUUID();
        UUID merchantWalletId = UUID.randomUUID();
        UUID otherWalletId = UUID.randomUUID();

        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(ownerId), eq("INR")))
                .thenReturn(merchantWalletId);
        when(walletClient.provisionMerchantWallet(any(UUID.class), eq(otherOwnerId), eq("INR")))
                .thenReturn(otherWalletId);

        String userToken = mintToken(ownerId, Set.of(RoleName.ROLE_USER));
        String merchantToken = mintToken(ownerId, Set.of(RoleName.ROLE_MERCHANT));
        String otherUserToken = mintToken(otherOwnerId, Set.of(RoleName.ROLE_USER));
        String otherMerchantToken = mintToken(otherOwnerId, Set.of(RoleName.ROLE_MERCHANT));
        String adminToken = mintToken(UUID.randomUUID(), Set.of(RoleName.ROLE_ADMIN));

        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessName\":\"Ping Cafe\",\"businessCategory\":\"FOOD\",\"defaultCurrency\":\"INR\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/merchants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessName\":\"Other Cafe\",\"businessCategory\":\"FOOD\",\"defaultCurrency\":\"INR\"}"))
                .andExpect(status().isCreated());

        // Endpoint subscribed ONLY to PAYMENT_SUCCEEDED should still receive WEBHOOK_TEST_PING
        String webhookUrl = "http://127.0.0.1:" + serverPort + "/webhook";
        MvcResult reg = mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + webhookUrl + "\",\"events\":[\"PAYMENT_SUCCEEDED\"]}"))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode regJson = objectMapper.readTree(reg.getResponse().getContentAsString());
        UUID webhookId = UUID.fromString(regJson.get("id").asText());
        String signingSecret = regJson.get("signingSecret").asText();

        // Disabled endpoint cannot be pinged -> 422
        MvcResult disabledReg = mockMvc.perform(post("/api/v1/merchants/me/webhooks")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + webhookUrl + "\",\"events\":[\"PAYMENT_SUCCEEDED\"]}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID disabledId = UUID.fromString(
                objectMapper.readTree(disabledReg.getResponse().getContentAsString()).get("id").asText());
        jdbcTemplate.update("UPDATE webhook_endpoints SET status = 'DISABLED' WHERE id = ?", disabledId);

        mockMvc.perform(post("/api/v1/merchants/me/webhooks/" + disabledId + "/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("WEBHOOK_DISABLED"));

        // Another merchant gets 404; ADMIN gets 403
        mockMvc.perform(post("/api/v1/merchants/me/webhooks/" + webhookId + "/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherMerchantToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("WEBHOOK_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/merchants/me/webhooks/" + webhookId + "/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));
        mockMvc.perform(get("/api/v1/merchants/me/webhook-deliveries")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN_OPERATION"));

        // Active webhook ping returns 202 and dispatches directly
        mockMvc.perform(post("/api/v1/merchants/me/webhooks/" + webhookId + "/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.webhookEndpointId").value(webhookId.toString()))
                .andExpect(jsonPath("$.eventType").value("WEBHOOK_TEST_PING"));

        assertThat(outboxDispatcher.dispatchPendingBatch()).isEqualTo(1);
        assertThat(hitCount.get()).isEqualTo(1);
        assertThat(receivedEventType.get()).isEqualTo("WEBHOOK_TEST_PING");

        // Second ping fails with 500 -> shows up under RETRY filter
        responseStatus.set(500);
        mockMvc.perform(post("/api/v1/merchants/me/webhooks/" + webhookId + "/ping")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isAccepted());
        assertThat(outboxDispatcher.dispatchPendingBatch()).isEqualTo(1);

        // Delivery log: ALL returns 2 rows with masked signature and no secret leak
        MvcResult logRes = mockMvc.perform(get("/api/v1/merchants/me/webhook-deliveries?webhookId=" + webhookId + "&size=250")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andReturn();
        String logBody = logRes.getResponse().getContentAsString();
        assertThat(logBody).doesNotContain(signingSecret);
        assertThat(logBody).contains("X-PayFlow-Signature: t=").contains(",v1=••••");

        // Filter DELIVERED -> 1 row (200)
        mockMvc.perform(get("/api/v1/merchants/me/webhook-deliveries?status=DELIVERED")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].deliveryStatus").value("DELIVERED"))
                .andExpect(jsonPath("$.content[0].httpStatus").value(200))
                .andExpect(jsonPath("$.content[0].eventType").value("WEBHOOK_TEST_PING"));

        // Filter RETRY -> 1 row (500)
        mockMvc.perform(get("/api/v1/merchants/me/webhook-deliveries?status=RETRY")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].deliveryStatus").value("RETRY"))
                .andExpect(jsonPath("$.content[0].httpStatus").value(500));

        // Invalid status filter -> 422
        mockMvc.perform(get("/api/v1/merchants/me/webhook-deliveries?status=BOGUS")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + merchantToken))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DELIVERY_STATUS"));

        // Other merchant sees 0 deliveries
        mockMvc.perform(get("/api/v1/merchants/me/webhook-deliveries")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherMerchantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    private static String mintToken(UUID userId, Set<RoleName> roles) {
        Instant now = Instant.now();
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_JWT_SECRET));
        return Jwts.builder()
                .issuer("payflow-enterprise")
                .subject(userId.toString())
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofMinutes(15))))
                .claim("roles", roles.stream().map(Enum::name).toList())
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }
}

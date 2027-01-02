package com.payflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.util.HashUtils;
import com.payflow.merchant.integration.HttpPaymentOrchestrationClient;
import com.payflow.merchant.integration.IdentityRoleClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.integration.MerchantWalletClient.AccountSnapshot;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingPayload;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingResponse;
import com.payflow.merchant.security.RoleName;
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

@AutoConfigureMockMvc
class OutboxWebhookIntegrationTest extends AbstractIntegrationTest {

    private static final String TEST_JWT_SECRET =
            "cGF5Zmxvdy10ZXN0LW9ubHktand0LXNlY3JldC1rZXktbm90LWZvci1wcm9kIQ==";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OutboxDispatcher outboxDispatcher;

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

        // Attempts 1..4 keep status PENDING with backoff next_attempt_at in the future
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(outboxDispatcher.dispatchPendingBatch()).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT attempts FROM outbox_events", Integer.class))
                    .isEqualTo(attempt);
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM outbox_events", String.class))
                    .isEqualTo("PENDING");
            Timestamp nextAttempt = jdbcTemplate.queryForObject(
                    "SELECT next_attempt_at FROM outbox_events", Timestamp.class);
            assertThat(nextAttempt.toInstant()).isAfter(Instant.now());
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

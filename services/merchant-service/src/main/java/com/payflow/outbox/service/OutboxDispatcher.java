package com.payflow.outbox.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.merchant.domain.WebhookEndpoint;
import com.payflow.merchant.domain.WebhookEndpointStatus;
import com.payflow.merchant.repository.WebhookEndpointRepository;
import com.payflow.outbox.config.OutboxProperties;
import com.payflow.outbox.domain.OutboxEvent;
import com.payflow.outbox.domain.WebhookDelivery;
import com.payflow.outbox.domain.WebhookDeliveryStatus;
import com.payflow.outbox.repository.OutboxEventRepository;
import com.payflow.outbox.repository.WebhookDeliveryRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/**
 * Polls due outbox events using PostgreSQL {@code SELECT ... FOR UPDATE SKIP LOCKED}, delivers
 * signed webhooks ({@code X-PayFlow-Signature: t=<unix>,v1=<hex>}), writes delivery audit rows,
 * retries with exponential backoff, and dead-letters events to {@code FAILED_PERMANENT} after
 * {@code maxAttempts}.
 */
@Service
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxDispatcher {

    public static final String EVENT_ID_HEADER = "X-PayFlow-Event-Id";
    public static final String EVENT_TYPE_HEADER = "X-PayFlow-Event-Type";
    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxEventRepository outboxEventRepository;
    private final WebhookEndpointRepository webhookEndpointRepository;
    private final WebhookDeliveryRepository webhookDeliveryRepository;
    private final WebhookSignatureService signatureService;
    private final OutboxProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final RestClient restClient;

    public OutboxDispatcher(
            OutboxEventRepository outboxEventRepository,
            WebhookEndpointRepository webhookEndpointRepository,
            WebhookDeliveryRepository webhookDeliveryRepository,
            WebhookSignatureService signatureService,
            OutboxProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository);
        this.webhookEndpointRepository = Objects.requireNonNull(webhookEndpointRepository);
        this.webhookDeliveryRepository = Objects.requireNonNull(webhookDeliveryRepository);
        this.signatureService = Objects.requireNonNull(signatureService);
        this.properties = Objects.requireNonNull(properties);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.clock = Objects.requireNonNull(clock);
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.connectTimeout().toMillis());
        factory.setReadTimeout((int) properties.readTimeout().toMillis());
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Scheduled(fixedDelayString = "${payflow.outbox.poll-interval-ms:5000}")
    public void scheduledDispatch() {
        dispatchPendingBatch();
    }

    /**
     * Claims and dispatches one batch of due outbox events. Returns the number of events claimed.
     */
    public int dispatchPendingBatch() {
        Instant now = Instant.now(clock);
        List<OutboxEvent> claimed = transactionTemplate.execute(status -> {
            List<OutboxEvent> events = outboxEventRepository.claimDueEvents(now, properties.batchSize());
            for (OutboxEvent event : events) {
                event.markProcessing(now.plus(properties.processingLease()));
            }
            return events.isEmpty() ? List.<OutboxEvent>of() : outboxEventRepository.saveAllAndFlush(events);
        });
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        for (OutboxEvent event : claimed) {
            processEvent(event);
        }
        return claimed.size();
    }

    private void processEvent(OutboxEvent event) {
        Instant now = Instant.now(clock);
        List<WebhookEndpoint> targets = resolveMatchingEndpoints(event);
        if (targets.isEmpty()) {
            transactionTemplate.executeWithoutResult(status ->
                    outboxEventRepository.findById(event.getId()).ifPresent(managed -> {
                        managed.markPublished(now);
                        outboxEventRepository.saveAndFlush(managed);
                    }));
            return;
        }

        int attemptNumber = event.getAttempts() + 1;
        boolean allDelivered = true;
        String lastError = null;

        for (WebhookEndpoint endpoint : targets) {
            DeliveryOutcome outcome = deliverToEndpoint(event, endpoint, now);
            webhookDeliveryRepository.saveAndFlush(new WebhookDelivery(
                    event.getId(),
                    endpoint.getId(),
                    attemptNumber,
                    outcome.httpStatus(),
                    outcome.snippet(),
                    outcome.delivered() ? WebhookDeliveryStatus.DELIVERED : WebhookDeliveryStatus.FAILED,
                    now
            ));
            if (!outcome.delivered()) {
                allDelivered = false;
                lastError = outcome.snippet();
            }
        }

        final boolean succeeded = allDelivered;
        final String finalError = lastError;
        transactionTemplate.executeWithoutResult(status ->
                outboxEventRepository.findById(event.getId()).ifPresent(managed -> {
                    if (succeeded) {
                        managed.markPublished(now);
                        log.info("Outbox event published [eventId={}, eventType={}, attempt={}]",
                                managed.getId(), managed.getEventType(), attemptNumber);
                    } else {
                        Duration backoff = properties.baseBackoff().multipliedBy(1L << Math.min(attemptNumber - 1, 10));
                        managed.recordRetryOrDeadLetter(finalError, now.plus(backoff), properties.maxAttempts());
                        log.warn("Outbox event delivery failed [eventId={}, eventType={}, attempt={}, status={}]",
                                managed.getId(), managed.getEventType(), attemptNumber, managed.getStatus());
                    }
                    outboxEventRepository.saveAndFlush(managed);
                }));
    }

    private DeliveryOutcome deliverToEndpoint(OutboxEvent event, WebhookEndpoint endpoint, Instant now) {
        String signature = signatureService.signHeader(
                endpoint.getSigningSecret(), now.getEpochSecond(), event.getPayload());
        try {
            var response = restClient.post()
                    .uri(endpoint.getUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(SIGNATURE_HEADER_NAME, signature)
                    .header(EVENT_ID_HEADER, event.getId().toString())
                    .header(EVENT_TYPE_HEADER, event.getEventType())
                    .body(event.getPayload())
                    .exchange((req, res) -> {
                        int code = res.getStatusCode().value();
                        String snippet = null;
                        try {
                            byte[] bodyBytes = res.getBody().readNBytes(WebhookDelivery.MAX_SNIPPET_LENGTH);
                            snippet = new String(bodyBytes, java.nio.charset.StandardCharsets.UTF_8);
                        } catch (Exception ignored) {
                            // Keep snippet null
                        }
                        return new DeliveryOutcome(code >= 200 && code < 300, code, snippet);
                    });
            return response != null ? response : new DeliveryOutcome(false, null, "Empty HTTP response");
        } catch (Exception ex) {
            return new DeliveryOutcome(false, null, ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }

    private static final String SIGNATURE_HEADER_NAME = WebhookSignatureService.SIGNATURE_HEADER;

    private List<WebhookEndpoint> resolveMatchingEndpoints(OutboxEvent event) {
        UUID merchantId = extractMerchantId(event.getPayload());
        if (merchantId == null) {
            return List.of();
        }
        if ("WEBHOOK_TEST_PING".equals(event.getEventType())) {
            return webhookEndpointRepository.findById(event.getAggregateId())
                    .filter(ep -> merchantId.equals(ep.getMerchantId()))
                    .filter(ep -> ep.getStatus() == WebhookEndpointStatus.ACTIVE)
                    .map(List::of)
                    .orElseGet(List::of);
        }
        return webhookEndpointRepository.findAllByMerchantIdOrderByCreatedAtDescIdDesc(merchantId).stream()
                .filter(ep -> ep.getStatus() == WebhookEndpointStatus.ACTIVE)
                .filter(ep -> subscribesTo(ep.getSubscribedEvents(), event.getEventType()))
                .toList();
    }

    private UUID extractMerchantId(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            if (root != null && root.hasNonNull("merchantId")) {
                return UUID.fromString(root.get("merchantId").asText());
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private boolean subscribesTo(String subscribedEventsJson, String eventType) {
        try {
            JsonNode array = objectMapper.readTree(subscribedEventsJson);
            if (array != null && array.isArray()) {
                for (JsonNode node : array) {
                    if (eventType.equals(node.asText()) || "*".equals(node.asText())) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
            return false;
        }
        return false;
    }

    private record DeliveryOutcome(boolean delivered, Integer httpStatus, String snippet) {
    }
}

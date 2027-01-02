package com.payflow.outbox.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.outbox.config.PaymentOutboxProperties;
import com.payflow.outbox.domain.OutboxEvent;
import com.payflow.outbox.repository.OutboxEventRepository;
import com.payflow.payment.integration.InternalClientProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/**
 * Lease-safe relay polling {@code payment-service}'s transactional outbox using
 * {@code SELECT ... FOR UPDATE SKIP LOCKED} and forwarding merchant-facing events
 * ({@code merchantId} present in payload) idempotently to {@code merchant-service}.
 */
@Service
@EnableConfigurationProperties(PaymentOutboxProperties.class)
public class PaymentOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutboxRelay.class);

    private final OutboxEventRepository outboxEventRepository;
    private final RestClient merchantRestClient;
    private final InternalClientProperties clientProperties;
    private final PaymentOutboxProperties outboxProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public PaymentOutboxRelay(
            OutboxEventRepository outboxEventRepository,
            @Qualifier("merchantRestClient") RestClient merchantRestClient,
            InternalClientProperties clientProperties,
            PaymentOutboxProperties outboxProperties,
            ObjectMapper objectMapper,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.outboxEventRepository = Objects.requireNonNull(outboxEventRepository, "outboxEventRepository must not be null");
        this.merchantRestClient = Objects.requireNonNull(merchantRestClient, "merchantRestClient must not be null");
        this.clientProperties = Objects.requireNonNull(clientProperties, "clientProperties must not be null");
        this.outboxProperties = Objects.requireNonNull(outboxProperties, "outboxProperties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactionTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    @Scheduled(fixedDelayString = "${payflow.outbox.poll-interval-ms:5000}")
    public void scheduledRelay() {
        relayPendingBatch();
    }

    /**
     * Claims and relays one batch of due outbox events. Returns the number of events claimed.
     */
    public int relayPendingBatch() {
        Instant now = Instant.now(clock);
        List<OutboxEvent> claimed = transactionTemplate.execute(status -> {
            List<OutboxEvent> events = outboxEventRepository.claimDueEvents(now, outboxProperties.batchSize());
            for (OutboxEvent event : events) {
                event.markProcessing(now.plus(outboxProperties.processingLease()));
            }
            return events.isEmpty() ? List.<OutboxEvent>of() : outboxEventRepository.saveAllAndFlush(events);
        });
        if (claimed == null || claimed.isEmpty()) {
            return 0;
        }
        for (OutboxEvent event : claimed) {
            relayEvent(event);
        }
        return claimed.size();
    }

    private void relayEvent(OutboxEvent event) {
        Instant now = Instant.now(clock);
        JsonNode payloadNode;
        try {
            payloadNode = objectMapper.readTree(event.getPayload());
        } catch (Exception ex) {
            recordFailure(event, now, "Invalid JSON payload: " + ex.getMessage());
            return;
        }

        if (payloadNode == null || !payloadNode.hasNonNull("merchantId")) {
            markPublished(event, now, "skipped-non-merchant");
            return;
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", event.getId());
        body.put("aggregateType", event.getAggregateType());
        body.put("aggregateId", event.getAggregateId());
        body.put("eventType", event.getEventType());
        body.put("payload", payloadNode);
        body.put("createdAt", event.getCreatedAt());

        try {
            RestClient.RequestBodySpec req = merchantRestClient.post()
                    .uri("internal/v1/outbox/events")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Service-Token", clientProperties.internalServiceToken());
            String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
            if (correlationId != null && !correlationId.isBlank()) {
                req.header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId);
            }
            RelayOutcome outcome = req.body(body)
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        if (code >= 200 && code < 300) {
                            return new RelayOutcome(true, null);
                        }
                        return new RelayOutcome(false, "HTTP " + code + " from merchant-service");
                    });
            if (outcome != null && outcome.delivered()) {
                markPublished(event, now, "relayed");
            } else {
                recordFailure(event, now, outcome != null ? outcome.error() : "Empty HTTP response from merchant-service");
            }
        } catch (Exception ex) {
            recordFailure(event, now, ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }

    private void markPublished(OutboxEvent event, Instant now, String mode) {
        transactionTemplate.executeWithoutResult(status ->
                outboxEventRepository.findById(event.getId()).ifPresent(managed -> {
                    managed.markPublished(now);
                    outboxEventRepository.saveAndFlush(managed);
                    log.info("Payment outbox event published [eventId={}, eventType={}, mode={}]",
                            managed.getId(), managed.getEventType(), mode);
                }));
    }

    private void recordFailure(OutboxEvent event, Instant now, String error) {
        int attemptNumber = event.getAttempts() + 1;
        Duration backoff = outboxProperties.baseBackoff().multipliedBy(1L << Math.min(attemptNumber - 1, 10));
        transactionTemplate.executeWithoutResult(status ->
                outboxEventRepository.findById(event.getId()).ifPresent(managed -> {
                    managed.recordRetryOrDeadLetter(error, now.plus(backoff), outboxProperties.maxAttempts());
                    outboxEventRepository.saveAndFlush(managed);
                    log.warn("Payment outbox event relay failed [eventId={}, eventType={}, attempt={}, status={}]",
                            managed.getId(), managed.getEventType(), attemptNumber, managed.getStatus());
                }));
    }

    private record RelayOutcome(boolean delivered, String error) {
    }
}

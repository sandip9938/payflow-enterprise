package com.payflow.merchant.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.PagedResponse;
import com.payflow.merchant.api.dto.RegisterWebhookRequest;
import com.payflow.merchant.api.dto.WebhookCreatedResponse;
import com.payflow.merchant.api.dto.WebhookDeliveryResponse;
import com.payflow.merchant.api.dto.WebhookPingResponse;
import com.payflow.merchant.api.dto.WebhookSummaryResponse;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.WebhookEndpoint;
import com.payflow.merchant.domain.WebhookEndpointStatus;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.repository.WebhookEndpointRepository;
import com.payflow.outbox.config.OutboxProperties;
import com.payflow.outbox.domain.OutboxEvent;
import com.payflow.outbox.domain.OutboxStatus;
import com.payflow.outbox.domain.WebhookDeliveryStatus;
import com.payflow.outbox.repository.WebhookDeliveryRepository;
import com.payflow.outbox.service.OutboxService;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WebhookService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final Set<String> ALLOWED_DELIVERY_FILTERS = Set.of("DELIVERED", "RETRY", "FAILED_PERMANENT");
    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);

    private final MerchantRepository merchantRepository;
    private final WebhookEndpointRepository webhookEndpointRepository;
    private final WebhookDeliveryRepository webhookDeliveryRepository;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;
    private final OutboxProperties outboxProperties;
    private final Clock clock;

    public WebhookService(
            MerchantRepository merchantRepository,
            WebhookEndpointRepository webhookEndpointRepository,
            WebhookDeliveryRepository webhookDeliveryRepository,
            OutboxService outboxService,
            ObjectMapper objectMapper,
            OutboxProperties outboxProperties,
            Clock clock
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository);
        this.webhookEndpointRepository = Objects.requireNonNull(webhookEndpointRepository);
        this.webhookDeliveryRepository = Objects.requireNonNull(webhookDeliveryRepository);
        this.outboxService = Objects.requireNonNull(outboxService);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.outboxProperties = Objects.requireNonNull(outboxProperties);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public WebhookCreatedResponse registerWebhook(UUID ownerUserId, RegisterWebhookRequest request) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String validatedUrl = validateWebhookUrl(
                request.url(), Boolean.TRUE.equals(outboxProperties.allowInsecureHttp()));
        List<String> events = request.events().stream().map(String::trim).distinct().toList();
        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));

        byte[] secretBytes = new byte[24];
        SECURE_RANDOM.nextBytes(secretBytes);
        String signingSecret = "whsec_" + HEX.formatHex(secretBytes);

        WebhookEndpoint endpoint = new WebhookEndpoint(
                merchant.getId(), validatedUrl, signingSecret, serialize(events));
        WebhookEndpoint saved = webhookEndpointRepository.saveAndFlush(endpoint);

        log.info("Registered webhook endpoint [webhookId={}, merchantId={}, eventCount={}]",
                saved.getId(), merchant.getId(), events.size());
        return new WebhookCreatedResponse(
                saved.getId(), saved.getUrl(), signingSecret, events, saved.getStatus(), saved.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<WebhookSummaryResponse> listWebhooks(UUID ownerUserId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));
        return webhookEndpointRepository.findAllByMerchantIdOrderByCreatedAtDescIdDesc(merchant.getId()).stream()
                .map(ep -> new WebhookSummaryResponse(
                        ep.getId(), ep.getUrl(), deserialize(ep.getSubscribedEvents()), ep.getStatus(), ep.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public PagedResponse<WebhookDeliveryResponse> listDeliveries(
            UUID ownerUserId,
            UUID webhookId,
            String statusFilter,
            int page,
            int size
    ) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));

        String normalizedStatus = null;
        if (statusFilter != null && !statusFilter.isBlank()) {
            normalizedStatus = statusFilter.trim().toUpperCase(Locale.ROOT);
            if (!ALLOWED_DELIVERY_FILTERS.contains(normalizedStatus)) {
                throw new BusinessRuleException(
                        "INVALID_DELIVERY_STATUS",
                        "Status filter must be one of DELIVERED, RETRY, or FAILED_PERMANENT."
                );
            }
        }

        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Page<WebhookDeliveryRepository.DeliveryProjection> result = webhookDeliveryRepository.findMerchantDeliveries(
                merchant.getId(), webhookId, normalizedStatus, PageRequest.of(safePage, safeSize));

        return PagedResponse.from(result.map(row -> {
            String deliveryStatus = row.rawStatus() == WebhookDeliveryStatus.DELIVERED
                    ? "DELIVERED"
                    : (row.outboxStatus() == OutboxStatus.FAILED_PERMANENT ? "FAILED_PERMANENT" : "RETRY");
            String maskedSig = "X-PayFlow-Signature: t=" + row.deliveredAt().getEpochSecond() + ",v1=••••";
            return new WebhookDeliveryResponse(
                    row.id(),
                    row.outboxEventId(),
                    row.webhookEndpointId(),
                    row.endpointUrl(),
                    row.eventType(),
                    row.attemptNumber(),
                    row.httpStatus(),
                    row.responseSnippet(),
                    deliveryStatus,
                    row.outboxStatus().name(),
                    row.nextAttemptAt(),
                    maskedSig,
                    row.deliveredAt()
            );
        }));
    }

    @Transactional
    public WebhookPingResponse sendTestPing(UUID ownerUserId, UUID webhookId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(webhookId, "webhookId must not be null");
        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));
        WebhookEndpoint endpoint = webhookEndpointRepository.findById(webhookId)
                .filter(ep -> merchant.getId().equals(ep.getMerchantId()))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "WEBHOOK_NOT_FOUND",
                        "Webhook endpoint was not found for this merchant."
                ));
        if (endpoint.getStatus() != WebhookEndpointStatus.ACTIVE) {
            throw new BusinessRuleException(
                    "WEBHOOK_DISABLED",
                    "Cannot send a test ping to a disabled webhook endpoint."
            );
        }

        Instant now = Instant.now(clock);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("merchantId", merchant.getId().toString());
        payload.put("webhookId", endpoint.getId().toString());
        payload.put("event", "WEBHOOK_TEST_PING");
        payload.put("pingedAt", now.toString());

        OutboxEvent event = outboxService.enqueue("WEBHOOK_ENDPOINT", endpoint.getId(), "WEBHOOK_TEST_PING", payload);
        log.info("Enqueued webhook test ping [eventId={}, webhookId={}, merchantId={}]",
                event.getId(), endpoint.getId(), merchant.getId());
        return new WebhookPingResponse(event.getId(), endpoint.getId(), event.getEventType(), now);
    }

    /**
     * Validates webhook destination URL format and, when {@code allowInsecureHttp} is {@code false},
     * enforces HTTPS and rejects loopback, link-local, site-local, any-local, and multicast hosts
     * (DNS pinning at delivery time is deferred as optional hardening).
     */
    public static String validateWebhookUrl(String url, boolean allowInsecureHttp) {
        if (url == null || url.isBlank()) {
            throw new BusinessRuleException("INVALID_WEBHOOK_URL", "Webhook URL must not be blank.");
        }
        String trimmed = url.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException("INVALID_WEBHOOK_URL", "Webhook URL is malformed.");
        }
        String scheme = uri.getScheme();
        String rawHost = uri.getHost();
        if (scheme == null || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                || rawHost == null || rawHost.isBlank()) {
            throw new BusinessRuleException(
                    "INVALID_WEBHOOK_URL",
                    "Webhook URL must be a valid http or https URL with a host."
            );
        }
        if (!allowInsecureHttp) {
            if (!"https".equalsIgnoreCase(scheme)) {
                throw new BusinessRuleException(
                        "INVALID_WEBHOOK_URL",
                        "Webhook URL must use https when insecure HTTP is disabled."
                );
            }
            String host = rawHost.startsWith("[") && rawHost.endsWith("]")
                    ? rawHost.substring(1, rawHost.length() - 1)
                    : rawHost;
            String normalizedHost = host.toLowerCase(Locale.ROOT);
            if ("localhost".equals(normalizedHost) || normalizedHost.endsWith(".localhost")) {
                throw new BusinessRuleException(
                        "INVALID_WEBHOOK_URL",
                        "Webhook URL must not target a localhost address."
                );
            }
            rejectDisallowedAddresses(host);
        }
        return trimmed;
    }

    private static void rejectDisallowedAddresses(String host) {
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            for (InetAddress address : addresses) {
                if (address.isLoopbackAddress()
                        || address.isLinkLocalAddress()
                        || address.isSiteLocalAddress()
                        || address.isAnyLocalAddress()
                        || address.isMulticastAddress()) {
                    throw new BusinessRuleException(
                            "INVALID_WEBHOOK_URL",
                            "Webhook URL must not target a private, loopback, or link-local address."
                    );
                }
            }
        } catch (UnknownHostException ignored) {
            // Hostname could not be resolved in this environment; allow syntactically valid HTTPS host.
        }
    }

    private String serialize(List<String> events) {
        try {
            return objectMapper.writeValueAsString(events);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize webhook events", ex);
        }
    }

    private List<String> deserialize(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }
}

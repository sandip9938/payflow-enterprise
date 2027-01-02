package com.payflow.merchant.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.merchant.api.dto.RegisterWebhookRequest;
import com.payflow.merchant.api.dto.WebhookCreatedResponse;
import com.payflow.merchant.api.dto.WebhookSummaryResponse;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.WebhookEndpoint;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.repository.WebhookEndpointRepository;
import com.payflow.outbox.config.OutboxProperties;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WebhookService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);

    private final MerchantRepository merchantRepository;
    private final WebhookEndpointRepository webhookEndpointRepository;
    private final ObjectMapper objectMapper;
    private final OutboxProperties outboxProperties;

    public WebhookService(
            MerchantRepository merchantRepository,
            WebhookEndpointRepository webhookEndpointRepository,
            ObjectMapper objectMapper,
            OutboxProperties outboxProperties
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository);
        this.webhookEndpointRepository = Objects.requireNonNull(webhookEndpointRepository);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.outboxProperties = Objects.requireNonNull(outboxProperties);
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

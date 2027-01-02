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
import java.net.URI;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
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

    public WebhookService(
            MerchantRepository merchantRepository,
            WebhookEndpointRepository webhookEndpointRepository,
            ObjectMapper objectMapper
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository);
        this.webhookEndpointRepository = Objects.requireNonNull(webhookEndpointRepository);
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    @Transactional
    public WebhookCreatedResponse registerWebhook(UUID ownerUserId, RegisterWebhookRequest request) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String validatedUrl = validateWebhookUrl(request.url());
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

    private static String validateWebhookUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new BusinessRuleException("INVALID_WEBHOOK_URL", "Webhook URL must not be blank.");
        }
        String trimmed = url.trim();
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null || (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                    || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new BusinessRuleException(
                        "INVALID_WEBHOOK_URL",
                        "Webhook URL must be a valid http or https URL with a host."
                );
            }
            return trimmed;
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException("INVALID_WEBHOOK_URL", "Webhook URL is malformed.");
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

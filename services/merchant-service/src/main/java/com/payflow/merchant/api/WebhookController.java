package com.payflow.merchant.api;

import com.payflow.common.web.PagedResponse;
import com.payflow.merchant.api.dto.RegisterWebhookRequest;
import com.payflow.merchant.api.dto.WebhookCreatedResponse;
import com.payflow.merchant.api.dto.WebhookDeliveryResponse;
import com.payflow.merchant.api.dto.WebhookPingResponse;
import com.payflow.merchant.api.dto.WebhookSummaryResponse;
import com.payflow.merchant.security.SecurityUtils;
import com.payflow.merchant.service.WebhookService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/merchants/me")
public class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
        this.webhookService = Objects.requireNonNull(webhookService, "webhookService must not be null");
    }

    @PostMapping("/webhooks")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<WebhookCreatedResponse> register(@Valid @RequestBody RegisterWebhookRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(webhookService.registerWebhook(SecurityUtils.getCurrentUserId(), request));
    }

    @GetMapping("/webhooks")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<List<WebhookSummaryResponse>> list() {
        return ResponseEntity.ok(webhookService.listWebhooks(SecurityUtils.getCurrentUserId()));
    }

    @GetMapping("/webhook-deliveries")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<PagedResponse<WebhookDeliveryResponse>> listDeliveries(
            @RequestParam(required = false) UUID webhookId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        return ResponseEntity.ok(webhookService.listDeliveries(
                SecurityUtils.getCurrentUserId(), webhookId, status, page, size));
    }

    @PostMapping("/webhooks/{webhookId}/ping")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<WebhookPingResponse> ping(@PathVariable UUID webhookId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(webhookService.sendTestPing(SecurityUtils.getCurrentUserId(), webhookId));
    }
}

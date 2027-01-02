package com.payflow.merchant.api;

import com.payflow.merchant.api.dto.RegisterWebhookRequest;
import com.payflow.merchant.api.dto.WebhookCreatedResponse;
import com.payflow.merchant.api.dto.WebhookSummaryResponse;
import com.payflow.merchant.security.SecurityUtils;
import com.payflow.merchant.service.WebhookService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/merchants/me/webhooks")
public class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
        this.webhookService = Objects.requireNonNull(webhookService, "webhookService must not be null");
    }

    @PostMapping
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<WebhookCreatedResponse> register(@Valid @RequestBody RegisterWebhookRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(webhookService.registerWebhook(SecurityUtils.getCurrentUserId(), request));
    }

    @GetMapping
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<List<WebhookSummaryResponse>> list() {
        return ResponseEntity.ok(webhookService.listWebhooks(SecurityUtils.getCurrentUserId()));
    }
}

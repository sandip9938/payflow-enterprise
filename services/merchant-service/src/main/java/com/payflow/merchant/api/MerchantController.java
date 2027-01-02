package com.payflow.merchant.api;

import com.payflow.merchant.api.dto.ApiKeyIssuedResponse;
import com.payflow.merchant.api.dto.ApiKeySummaryResponse;
import com.payflow.merchant.api.dto.IssueApiKeyRequest;
import com.payflow.merchant.api.dto.MerchantApiContextResponse;
import com.payflow.merchant.api.dto.MerchantResponse;
import com.payflow.merchant.api.dto.OnboardMerchantRequest;
import com.payflow.merchant.security.MerchantApiKeyPrincipal;
import com.payflow.merchant.security.SecurityUtils;
import com.payflow.merchant.service.MerchantApiKeyService;
import com.payflow.merchant.service.MerchantService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/merchants")
public class MerchantController {

    private final MerchantService merchantService;
    private final MerchantApiKeyService apiKeyService;

    public MerchantController(MerchantService merchantService, MerchantApiKeyService apiKeyService) {
        this.merchantService = Objects.requireNonNull(merchantService, "merchantService must not be null");
        this.apiKeyService = Objects.requireNonNull(apiKeyService, "apiKeyService must not be null");
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT', 'ADMIN')")
    public ResponseEntity<MerchantResponse> onboard(@Valid @RequestBody OnboardMerchantRequest request) {
        UUID userId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.status(HttpStatus.CREATED).body(merchantService.onboardMerchant(userId, request));
    }

    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT')")
    public ResponseEntity<MerchantResponse> getMyMerchant() {
        return ResponseEntity.ok(merchantService.getMerchantByOwner(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/me/api-keys")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<ApiKeyIssuedResponse> issueApiKey(@Valid @RequestBody IssueApiKeyRequest request) {
        UUID userId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.status(HttpStatus.CREATED).body(apiKeyService.issueKey(userId, request));
    }

    @GetMapping("/me/api-keys")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<List<ApiKeySummaryResponse>> listApiKeys() {
        return ResponseEntity.ok(apiKeyService.listKeys(SecurityUtils.getCurrentUserId()));
    }

    @DeleteMapping("/me/api-keys/{keyId}")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<Void> revokeApiKey(@PathVariable UUID keyId) {
        apiKeyService.revokeKey(SecurityUtils.getCurrentUserId(), keyId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me/api-context")
    @PreAuthorize("hasAuthority('ROLE_MERCHANT_API_KEY')")
    public ResponseEntity<MerchantApiContextResponse> apiContext() {
        MerchantApiKeyPrincipal principal = SecurityUtils.getApiKeyPrincipal();
        return ResponseEntity.ok(new MerchantApiContextResponse(
                principal.merchantId(), principal.apiKeyId(), principal.ownerUserId(), principal.keyPrefix()));
    }
}

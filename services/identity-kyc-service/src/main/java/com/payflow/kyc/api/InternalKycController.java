package com.payflow.kyc.api;

import com.payflow.kyc.service.KycService;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal service-to-service endpoint exposing effective KYC limits to sibling microservices
 * (e.g., {@code payment-service}). Protected by {@code X-Internal-Service-Token} via
 * {@link com.payflow.kyc.config.InternalKycWebMvcConfig} and excluded from API Gateway routes.
 */
@RestController
@RequestMapping("/internal/v1/kyc")
public class InternalKycController {

    private final KycService kycService;

    public InternalKycController(KycService kycService) {
        this.kycService = Objects.requireNonNull(kycService, "kycService must not be null");
    }

    @GetMapping("/{userId}/limits")
    public ResponseEntity<InternalKycLimitsResponse> getLimits(@PathVariable UUID userId) {
        return ResponseEntity.ok(InternalKycLimitsResponse.from(kycService.getMyKyc(userId)));
    }
}

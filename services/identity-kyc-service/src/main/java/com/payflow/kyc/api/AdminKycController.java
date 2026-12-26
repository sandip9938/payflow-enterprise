package com.payflow.kyc.api;

import com.payflow.identity.security.SecurityUtils;
import com.payflow.kyc.service.KycService;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only REST endpoints for approving or rejecting pending KYC verification submissions.
 */
@RestController
@RequestMapping("/api/v1/admin/kyc")
public class AdminKycController {

    private final KycService kycService;

    public AdminKycController(KycService kycService) {
        this.kycService = Objects.requireNonNull(kycService, "kycService must not be null");
    }

    @PatchMapping("/{id}/decision")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AdminKycProfileResponse> decideKyc(
            @PathVariable UUID id,
            @Valid @RequestBody KycDecisionRequest request
    ) {
        UUID adminUserId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.ok(kycService.decideKyc(adminUserId, id, request));
    }
}

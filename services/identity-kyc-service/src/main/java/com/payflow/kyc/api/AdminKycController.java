package com.payflow.kyc.api;

import com.payflow.common.web.PagedResponse;
import com.payflow.identity.security.SecurityUtils;
import com.payflow.kyc.domain.KycStatus;
import com.payflow.kyc.service.KycService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin and Auditor REST endpoints for listing and deciding KYC verification submissions.
 */
@RestController
@Validated
@RequestMapping("/api/v1/admin/kyc")
public class AdminKycController {

    private final KycService kycService;

    public AdminKycController(KycService kycService) {
        this.kycService = Objects.requireNonNull(kycService, "kycService must not be null");
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")
    public ResponseEntity<PagedResponse<AdminKycProfileResponse>> listKycProfiles(
            @RequestParam(required = false) KycStatus status,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        return ResponseEntity.ok(kycService.listKycProfiles(status, page, size));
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

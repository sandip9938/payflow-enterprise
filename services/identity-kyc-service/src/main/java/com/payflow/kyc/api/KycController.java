package com.payflow.kyc.api;

import com.payflow.identity.security.SecurityUtils;
import com.payflow.kyc.service.KycService;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for submitting KYC verification requests and viewing the current user's KYC status and limits.
 */
@RestController
@RequestMapping("/api/v1/kyc")
public class KycController {

    private final KycService kycService;

    public KycController(KycService kycService) {
        this.kycService = Objects.requireNonNull(kycService, "kycService must not be null");
    }

    @PostMapping("/submissions")
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT')")
    public ResponseEntity<KycProfileResponse> submitKyc(@Valid @RequestBody KycSubmissionRequest request) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        KycProfileResponse response = kycService.submitKyc(currentUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT')")
    public ResponseEntity<KycProfileResponse> getMyKyc() {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.ok(kycService.getMyKyc(currentUserId));
    }
}

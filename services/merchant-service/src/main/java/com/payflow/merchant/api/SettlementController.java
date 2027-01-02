package com.payflow.merchant.api;

import com.payflow.common.web.PagedResponse;
import com.payflow.merchant.api.dto.SettlementDecisionRequest;
import com.payflow.merchant.api.dto.SettlementRequest;
import com.payflow.merchant.api.dto.SettlementResponse;
import com.payflow.merchant.domain.SettlementStatus;
import com.payflow.merchant.integration.HttpPaymentOrchestrationClient;
import com.payflow.merchant.security.SecurityUtils;
import com.payflow.merchant.service.SettlementService;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Merchant settlement payout request and Admin decision endpoints.
 */
@RestController
@Validated
public class SettlementController {

    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = Objects.requireNonNull(settlementService, "settlementService must not be null");
    }

    @PostMapping("/api/v1/merchants/me/settlements")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<SettlementResponse> requestSettlement(
            @RequestHeader(value = HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, required = false)
            String idempotencyKey,
            @Valid @RequestBody SettlementRequest request
    ) {
        UUID ownerUserId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(settlementService.requestSettlement(ownerUserId, idempotencyKey, request));
    }

    @GetMapping("/api/v1/merchants/me/settlements")
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<List<SettlementResponse>> listMySettlements() {
        return ResponseEntity.ok(settlementService.listMySettlements(SecurityUtils.getCurrentUserId()));
    }

    @GetMapping("/api/v1/admin/settlements")
    @PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")
    public ResponseEntity<PagedResponse<SettlementResponse>> listSettlementsForAdmin(
            @RequestParam(required = false) SettlementStatus status,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        return ResponseEntity.ok(settlementService.listSettlementsForAdmin(status, page, size));
    }

    @PatchMapping("/api/v1/admin/settlements/{settlementId}/decision")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<SettlementResponse> decideSettlement(
            @PathVariable UUID settlementId,
            @Valid @RequestBody SettlementDecisionRequest request
    ) {
        UUID adminUserId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.ok(settlementService.decideSettlement(settlementId, adminUserId, request));
    }
}

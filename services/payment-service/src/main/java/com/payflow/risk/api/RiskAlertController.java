package com.payflow.risk.api;

import com.payflow.common.web.PagedResponse;
import com.payflow.payment.security.SecurityUtils;
import com.payflow.risk.api.dto.ResolveRiskAlertRequest;
import com.payflow.risk.api.dto.RiskAlertResponse;
import com.payflow.risk.domain.RiskAlertStatus;
import com.payflow.risk.domain.RiskSeverity;
import com.payflow.risk.service.RiskAlertService;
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
 * Admin and Auditor API for inspecting and resolving velocity/limit risk alerts.
 * {@code ROLE_AUDITOR} has read-only access; only {@code ROLE_ADMIN} may resolve alerts.
 */
@RestController
@Validated
@RequestMapping("/api/v1/admin/risk-alerts")
public class RiskAlertController {

    private final RiskAlertService riskAlertService;

    public RiskAlertController(RiskAlertService riskAlertService) {
        this.riskAlertService = Objects.requireNonNull(riskAlertService, "riskAlertService must not be null");
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")
    public ResponseEntity<PagedResponse<RiskAlertResponse>> listAlerts(
            @RequestParam(required = false) RiskAlertStatus status,
            @RequestParam(required = false) RiskSeverity severity,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) String ruleCode,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        return ResponseEntity.ok(riskAlertService.listAlerts(status, severity, userId, ruleCode, page, size));
    }

    @PatchMapping("/{alertId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<RiskAlertResponse> resolveAlert(
            @PathVariable UUID alertId,
            @Valid @RequestBody ResolveRiskAlertRequest request
    ) {
        return ResponseEntity.ok(riskAlertService.resolveAlert(
                alertId, SecurityUtils.getCurrentUserId(), request));
    }
}

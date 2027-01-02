package com.payflow.risk.api.dto;

import com.payflow.risk.domain.RiskAlertStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code PATCH /api/v1/admin/risk-alerts/{alertId}}.
 * The optional {@code note} is validated and omitted from application logs (free-text/PII hygiene).
 */
public record ResolveRiskAlertRequest(
        @NotNull(message = "status is required")
        RiskAlertStatus status,
        @Size(max = 500, message = "note must not exceed 500 characters")
        String note
) {

    @Override
    public String toString() {
        return "ResolveRiskAlertRequest[status=" + status + ", note=***REDACTED***]";
    }
}

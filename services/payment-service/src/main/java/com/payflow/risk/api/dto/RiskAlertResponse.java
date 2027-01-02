package com.payflow.risk.api.dto;

import com.payflow.risk.domain.RiskAlert;
import com.payflow.risk.domain.RiskAlertStatus;
import com.payflow.risk.domain.RiskSeverity;
import java.time.Instant;
import java.util.UUID;

public record RiskAlertResponse(
        UUID id,
        UUID paymentId,
        UUID userId,
        String ruleCode,
        RiskSeverity severity,
        RiskAlertStatus status,
        String details,
        UUID reviewedBy,
        Instant reviewedAt,
        Instant createdAt
) {

    public static RiskAlertResponse from(RiskAlert alert) {
        return new RiskAlertResponse(
                alert.getId(),
                alert.getPaymentId(),
                alert.getUserId(),
                alert.getRuleCode(),
                alert.getSeverity(),
                alert.getStatus(),
                alert.getDetails(),
                alert.getReviewedBy(),
                alert.getReviewedAt(),
                alert.getCreatedAt()
        );
    }
}

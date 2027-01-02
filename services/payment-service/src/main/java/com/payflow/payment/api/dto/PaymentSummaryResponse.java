package com.payflow.payment.api.dto;

import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Summary projection returned by {@code GET /api/v1/payments} and {@code GET /api/v1/payments/{paymentId}}.
 */
public record PaymentSummaryResponse(
        UUID id,
        String externalRef,
        PaymentType paymentType,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID merchantId,
        UUID journalId,
        UUID originalPaymentId,
        BigDecimal amount,
        BigDecimal feeAmount,
        String currency,
        PaymentStatus status,
        String failureReason,
        UUID initiatedBy,
        Instant createdAt,
        Instant updatedAt
) {

    public static PaymentSummaryResponse from(Payment payment) {
        return new PaymentSummaryResponse(
                payment.getId(),
                payment.getExternalRef(),
                payment.getPaymentType(),
                payment.getSourceAccountId(),
                payment.getDestinationAccountId(),
                payment.getMerchantId(),
                payment.getJournalId(),
                payment.getOriginalPaymentId(),
                payment.getAmount(),
                payment.getFeeAmount(),
                payment.getCurrency(),
                payment.getStatus(),
                payment.getFailureReason(),
                payment.getInitiatedBy(),
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );
    }
}

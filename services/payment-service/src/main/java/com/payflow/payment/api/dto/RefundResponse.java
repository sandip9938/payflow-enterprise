package com.payflow.payment.api.dto;

import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RefundResponse(
        UUID id,
        String externalRef,
        PaymentType paymentType,
        UUID originalPaymentId,
        PaymentStatus originalPaymentStatus,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID journalId,
        UUID originalJournalId,
        BigDecimal amount,
        BigDecimal totalRefunded,
        BigDecimal remainingRefundable,
        String currency,
        PaymentStatus status,
        Instant createdAt
) {
}

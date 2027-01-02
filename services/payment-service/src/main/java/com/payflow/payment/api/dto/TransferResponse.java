package com.payflow.payment.api.dto;

import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Response payload returned by {@code POST /api/v1/transfers}.
 */
public record TransferResponse(
        UUID id,
        String externalRef,
        PaymentType paymentType,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID journalId,
        BigDecimal amount,
        BigDecimal feeAmount,
        BigDecimal totalDebited,
        String currency,
        PaymentStatus status,
        BigDecimal newSourceBalance,
        Instant createdAt
) {
}

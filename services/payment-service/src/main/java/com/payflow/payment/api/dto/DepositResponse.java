package com.payflow.payment.api.dto;

import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Response payload returned upon completing (or replaying) a wallet deposit.
 */
public record DepositResponse(
        UUID id,
        String externalRef,
        PaymentType paymentType,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID journalId,
        BigDecimal amount,
        BigDecimal feeAmount,
        String currency,
        PaymentStatus status,
        BigDecimal newBalance,
        Instant createdAt
) {
}

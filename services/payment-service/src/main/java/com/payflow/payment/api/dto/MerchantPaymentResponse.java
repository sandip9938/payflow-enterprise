package com.payflow.payment.api.dto;

import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MerchantPaymentResponse(
        UUID id,
        String externalRef,
        PaymentType paymentType,
        UUID merchantId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        UUID journalId,
        BigDecimal amount,
        BigDecimal feeAmount,
        BigDecimal netMerchantAmount,
        String currency,
        PaymentStatus status,
        Instant createdAt
) {
}

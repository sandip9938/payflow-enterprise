package com.payflow.merchant.integration;

import java.math.BigDecimal;
import java.util.UUID;

public interface PaymentOrchestrationClient {

    PaymentClientResult collectMerchantPayment(String idempotencyKey, MerchantPaymentPayload payload);

    record MerchantPaymentPayload(
            UUID merchantId,
            UUID merchantOwnerUserId,
            UUID merchantWalletAccountId,
            int feeBps,
            UUID customerAccountId,
            BigDecimal amount,
            String currency,
            String description
    ) {
    }

    record PaymentClientResult(int status, String body) {
    }
}

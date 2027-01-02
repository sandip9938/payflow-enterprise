package com.payflow.payment.domain;

/**
 * Supported business payment classifications matching {@code chk_payments_payment_type}.
 */
public enum PaymentType {
    DEPOSIT,
    P2P_TRANSFER,
    MERCHANT_PAYMENT,
    REFUND,
    REVERSAL
}

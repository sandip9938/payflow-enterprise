package com.payflow.payment.domain;

/**
 * Processing lifecycle states for API idempotency records matching {@code chk_idempotency_status}.
 */
public enum IdempotencyStatus {
    IN_PROGRESS,
    COMPLETED,
    FAILED
}

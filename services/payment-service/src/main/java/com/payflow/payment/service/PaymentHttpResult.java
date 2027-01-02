package com.payflow.payment.service;

/**
 * HTTP status and serialized JSON response body returned by idempotent payment operations
 * so replays return the exact cached status and payload.
 */
public record PaymentHttpResult(int status, String body) {
}

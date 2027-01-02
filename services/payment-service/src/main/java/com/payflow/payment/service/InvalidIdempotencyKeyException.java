package com.payflow.payment.service;

import com.payflow.common.exception.PayFlowException;
import org.springframework.http.HttpStatus;

/**
 * Thrown when the {@code Idempotency-Key} header is missing, blank, or violates format/length
 * requirements ({@code 400 Bad Request}). Messages must never echo raw header values.
 */
public class InvalidIdempotencyKeyException extends PayFlowException {

    public static final String DEFAULT_ERROR_CODE = "INVALID_IDEMPOTENCY_KEY";
    public static final String DEFAULT_TITLE = "Invalid Idempotency Key";

    public InvalidIdempotencyKeyException(String message) {
        super(HttpStatus.BAD_REQUEST, DEFAULT_ERROR_CODE, DEFAULT_TITLE, message);
    }
}

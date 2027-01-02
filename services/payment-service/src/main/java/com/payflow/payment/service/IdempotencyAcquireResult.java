package com.payflow.payment.service;

import java.util.Objects;
import java.util.UUID;

/**
 * Outcome of attempting to acquire an {@code Idempotency-Key} slot for a money-moving request.
 */
public sealed interface IdempotencyAcquireResult
        permits IdempotencyAcquireResult.Acquired, IdempotencyAcquireResult.Replay {

    /**
     * Caller exclusively owns the newly inserted {@code IN_PROGRESS} slot and must execute
     * the operation and finalize it via {@link IdempotencyService#markCompleted} or
     * {@link IdempotencyService#markFailed}.
     */
    record Acquired(UUID recordId, String requestHash) implements IdempotencyAcquireResult {
        public Acquired {
            Objects.requireNonNull(recordId, "recordId must not be null");
            Objects.requireNonNull(requestHash, "requestHash must not be null");
        }
    }

    /**
     * An identical prior request already reached a replayable terminal response.
     */
    record Replay(int responseStatus, String responseBody) implements IdempotencyAcquireResult {
    }
}

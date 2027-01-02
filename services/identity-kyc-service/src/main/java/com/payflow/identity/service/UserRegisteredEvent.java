package com.payflow.identity.service;

import java.util.Objects;
import java.util.UUID;

/**
 * Domain event published inside the registration transaction once a new user row is persisted.
 * Carries only the non-PII user identifier; listeners performing external I/O must bind to
 * {@code AFTER_COMMIT}.
 */
public record UserRegisteredEvent(UUID userId) {

    public UserRegisteredEvent {
        Objects.requireNonNull(userId, "userId must not be null");
    }
}

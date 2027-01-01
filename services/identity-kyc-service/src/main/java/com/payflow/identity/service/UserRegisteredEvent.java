package com.payflow.identity.service;

import java.util.Objects;
import java.util.UUID;

/**
 * Domain event published inside the registration transaction once a new user row is persisted.
 * Listeners reacting with external I/O must bind to {@code AFTER_COMMIT}.
 */
public record UserRegisteredEvent(UUID userId, String email) {

    public UserRegisteredEvent {
        Objects.requireNonNull(userId, "userId must not be null");
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("email must not be blank");
        }
    }
}

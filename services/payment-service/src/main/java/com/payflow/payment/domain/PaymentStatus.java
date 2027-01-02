package com.payflow.payment.domain;

import com.payflow.common.exception.InvalidStateTransitionException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Payment lifecycle state machine matching {@code chk_payments_status}.
 *
 * <p>Legal transitions:</p>
 * <ul>
 *   <li>{@code INITIATED -> PENDING | FAILED}</li>
 *   <li>{@code PENDING -> PROCESSING | FAILED}</li>
 *   <li>{@code PROCESSING -> SUCCEEDED | FAILED}</li>
 *   <li>{@code SUCCEEDED -> PARTIALLY_REFUNDED | REFUNDED | REVERSED}</li>
 *   <li>{@code PARTIALLY_REFUNDED -> PARTIALLY_REFUNDED | REFUNDED}</li>
 *   <li>{@code FAILED}, {@code REFUNDED}, {@code REVERSED} are terminal</li>
 * </ul>
 */
public enum PaymentStatus {
    INITIATED,
    PENDING,
    PROCESSING,
    SUCCEEDED,
    FAILED,
    PARTIALLY_REFUNDED,
    REFUNDED,
    REVERSED;

    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED_TRANSITIONS = buildTransitionTable();

    private static Map<PaymentStatus, Set<PaymentStatus>> buildTransitionTable() {
        EnumMap<PaymentStatus, Set<PaymentStatus>> map = new EnumMap<>(PaymentStatus.class);
        map.put(INITIATED, EnumSet.of(PENDING, FAILED));
        map.put(PENDING, EnumSet.of(PROCESSING, FAILED));
        map.put(PROCESSING, EnumSet.of(SUCCEEDED, FAILED));
        map.put(SUCCEEDED, EnumSet.of(PARTIALLY_REFUNDED, REFUNDED, REVERSED));
        map.put(PARTIALLY_REFUNDED, EnumSet.of(PARTIALLY_REFUNDED, REFUNDED));
        map.put(FAILED, EnumSet.noneOf(PaymentStatus.class));
        map.put(REFUNDED, EnumSet.noneOf(PaymentStatus.class));
        map.put(REVERSED, EnumSet.noneOf(PaymentStatus.class));
        return map;
    }

    /**
     * Returns {@code true} if transitioning from {@code this} status to {@code next} is legal.
     */
    public boolean canTransitionTo(PaymentStatus next) {
        if (next == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.get(this).contains(next);
    }

    /**
     * Returns {@code true} for terminal states that permit no further transitions.
     */
    public boolean isTerminal() {
        return ALLOWED_TRANSITIONS.get(this).isEmpty();
    }

    /**
     * Validates the transition to {@code next} and returns {@code next}, throwing
     * {@link InvalidStateTransitionException} ({@code 409 Conflict}) if illegal.
     */
    public PaymentStatus requireTransitionTo(PaymentStatus next) {
        if (!canTransitionTo(next)) {
            throw new InvalidStateTransitionException(
                    "INVALID_PAYMENT_STATUS_TRANSITION",
                    "Invalid Payment Status Transition",
                    "Cannot transition payment from " + this + " to " + next + "."
            );
        }
        return next;
    }
}

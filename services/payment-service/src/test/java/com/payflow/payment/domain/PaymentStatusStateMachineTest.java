package com.payflow.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.common.exception.InvalidStateTransitionException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class PaymentStatusStateMachineTest {

    private static final Map<PaymentStatus, Set<PaymentStatus>> EXPECTED_LEGAL = expectedTransitions();

    private static Map<PaymentStatus, Set<PaymentStatus>> expectedTransitions() {
        EnumMap<PaymentStatus, Set<PaymentStatus>> map = new EnumMap<>(PaymentStatus.class);
        map.put(PaymentStatus.INITIATED, EnumSet.of(PaymentStatus.PENDING, PaymentStatus.FAILED));
        map.put(PaymentStatus.PENDING, EnumSet.of(PaymentStatus.PROCESSING, PaymentStatus.FAILED));
        map.put(PaymentStatus.PROCESSING, EnumSet.of(PaymentStatus.SUCCEEDED, PaymentStatus.FAILED));
        map.put(PaymentStatus.SUCCEEDED, EnumSet.of(
                PaymentStatus.PARTIALLY_REFUNDED, PaymentStatus.REFUNDED, PaymentStatus.REVERSED));
        map.put(PaymentStatus.PARTIALLY_REFUNDED, EnumSet.of(
                PaymentStatus.PARTIALLY_REFUNDED, PaymentStatus.REFUNDED));
        map.put(PaymentStatus.FAILED, EnumSet.noneOf(PaymentStatus.class));
        map.put(PaymentStatus.REFUNDED, EnumSet.noneOf(PaymentStatus.class));
        map.put(PaymentStatus.REVERSED, EnumSet.noneOf(PaymentStatus.class));
        return map;
    }

    static Stream<Arguments> allStatusPairs() {
        return Stream.of(PaymentStatus.values())
                .flatMap(from -> Stream.of(PaymentStatus.values())
                        .map(to -> Arguments.of(from, to, EXPECTED_LEGAL.get(from).contains(to))));
    }

    @ParameterizedTest(name = "{0} -> {1} allowed={2}")
    @MethodSource("allStatusPairs")
    void enforcesExactTransitionMatrixAcrossAll64Pairs(
            PaymentStatus from,
            PaymentStatus to,
            boolean expectedAllowed
    ) {
        assertThat(from.canTransitionTo(to)).isEqualTo(expectedAllowed);

        if (expectedAllowed) {
            assertThat(from.requireTransitionTo(to)).isEqualTo(to);
        } else {
            assertThatThrownBy(() -> from.requireTransitionTo(to))
                    .isInstanceOf(InvalidStateTransitionException.class)
                    .extracting("errorCode")
                    .isEqualTo("INVALID_PAYMENT_STATUS_TRANSITION");
        }
    }

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void rejectsNullTargetTransition(PaymentStatus from) {
        assertThat(from.canTransitionTo(null)).isFalse();
        assertThatThrownBy(() -> from.requireTransitionTo(null))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void terminalStatesMatchSpecification() {
        assertThat(PaymentStatus.FAILED.isTerminal()).isTrue();
        assertThat(PaymentStatus.REFUNDED.isTerminal()).isTrue();
        assertThat(PaymentStatus.REVERSED.isTerminal()).isTrue();

        assertThat(PaymentStatus.INITIATED.isTerminal()).isFalse();
        assertThat(PaymentStatus.PENDING.isTerminal()).isFalse();
        assertThat(PaymentStatus.PROCESSING.isTerminal()).isFalse();
        assertThat(PaymentStatus.SUCCEEDED.isTerminal()).isFalse();
        assertThat(PaymentStatus.PARTIALLY_REFUNDED.isTerminal()).isFalse();
    }
}

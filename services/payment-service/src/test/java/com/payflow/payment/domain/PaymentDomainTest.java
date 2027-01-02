package com.payflow.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.common.exception.InvalidStateTransitionException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class PaymentDomainTest {

    private static final String VALID_HASH = "a".repeat(64);

    @Test
    void paymentLifecycleTransitionsFollowStateMachineAndPopulateFields() {
        UUID src = UUID.randomUUID();
        UUID dst = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        Payment payment = new Payment(
                "PAY-REF-001", PaymentType.P2P_TRANSFER, src, dst, null, null,
                new BigDecimal("100.50"), new BigDecimal("2.00"), " inr ", UUID.randomUUID(), "{\"note\":\"hi\"}");

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.INITIATED);
        assertThat(payment.getAmount()).isEqualByComparingTo("100.5000");
        assertThat(payment.getFeeAmount()).isEqualByComparingTo("2.0000");
        assertThat(payment.getCurrency()).isEqualTo("INR");

        assertThatThrownBy(() -> payment.markSucceeded(journalId))
                .isInstanceOf(InvalidStateTransitionException.class);

        payment.markPending();
        payment.markProcessing();
        assertThatThrownBy(() -> payment.markSucceeded(null))
                .isInstanceOf(NullPointerException.class);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PROCESSING);
        assertThat(payment.getJournalId()).isNull();

        payment.markSucceeded(journalId);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payment.getJournalId()).isEqualTo(journalId);

        payment.markPartiallyRefunded();
        payment.markPartiallyRefunded();
        payment.markRefunded();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);

        assertThatThrownBy(payment::markReversed)
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void paymentValidatesInputsAndFailurePath() {
        UUID src = UUID.randomUUID();
        UUID dst = UUID.randomUUID();

        Payment failed = new Payment(
                "PAY-FAIL-001", PaymentType.DEPOSIT, src, dst, null, null,
                new BigDecimal("50.00"), BigDecimal.ZERO, "INR", null, null);
        failed.markFailed("  Insufficient funds  ");
        assertThat(failed.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.getFailureReason()).isEqualTo("Insufficient funds");
        assertThatThrownBy(failed::markPending)
                .isInstanceOf(InvalidStateTransitionException.class);

        assertThatThrownBy(() -> new Payment(
                " ", PaymentType.DEPOSIT, src, dst, null, null,
                new BigDecimal("10"), BigDecimal.ZERO, "INR", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Payment(
                "PAY-NEG", PaymentType.DEPOSIT, src, dst, null, null,
                BigDecimal.ZERO, BigDecimal.ZERO, "INR", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Payment(
                "PAY-FEE", PaymentType.DEPOSIT, src, dst, null, null,
                new BigDecimal("10"), new BigDecimal("-1"), "INR", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Payment(
                "PAY-CUR", PaymentType.DEPOSIT, src, dst, null, null,
                new BigDecimal("10"), BigDecimal.ZERO, "IN", null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void idempotencyKeyValidatesHashStateTransitionsExpiryAndRedactsPayload() {
        Instant now = Instant.parse("2027-01-02T09:00:00Z");
        IdempotencyKey key = new IdempotencyKey(
                UUID.randomUUID(), "key-abc-123", VALID_HASH, "POST /api/v1/transfers",
                now.plus(Duration.ofHours(24)));

        assertThat(key.getStatus()).isEqualTo(IdempotencyStatus.IN_PROGRESS);
        assertThat(key.matchesRequestHash(VALID_HASH)).isTrue();
        assertThat(key.matchesRequestHash("b".repeat(64))).isFalse();
        assertThat(key.matchesRequestHash("not-a-hash")).isFalse();
        assertThat(key.isExpired(now)).isFalse();
        assertThat(key.isExpired(now.plus(Duration.ofHours(24)))).isTrue();

        assertThatThrownBy(() -> key.markCompleted(99, "{}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> key.markCompleted(600, "{}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(key.getStatus()).isEqualTo(IdempotencyStatus.IN_PROGRESS);

        key.markCompleted(201, "{\"paymentId\":\"secret-response\"}");
        assertThat(key.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(key.getResponseStatus()).isEqualTo(201);
        assertThat(key.toString()).doesNotContain("secret-response").doesNotContain("key-abc-123");

        assertThatThrownBy(() -> key.markFailed(500, "{}"))
                .isInstanceOf(InvalidStateTransitionException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_ALREADY_FINALIZED");

        IdempotencyKey failedKey = new IdempotencyKey(
                UUID.randomUUID(), "key-fail-1", VALID_HASH, "POST /api/v1/transfers",
                now.plus(Duration.ofHours(24)));
        failedKey.markFailed(null, null);
        assertThat(failedKey.getStatus()).isEqualTo(IdempotencyStatus.FAILED);
        assertThat(failedKey.getResponseStatus()).isNull();
        assertThat(failedKey.getResponseBody()).isNull();

        assertThatThrownBy(() -> new IdempotencyKey(
                UUID.randomUUID(), "k2", "UPPERCASE".repeat(8), "POST /x", now.plusSeconds(60)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void entitiesUsePersistentIdOnlyForEqualsAndHashCode() {
        UUID id = UUID.randomUUID();
        Payment p1 = new Payment(
                "REF-A", PaymentType.DEPOSIT, UUID.randomUUID(), UUID.randomUUID(), null, null,
                new BigDecimal("10"), BigDecimal.ZERO, "INR", null, null);
        Payment p2 = new Payment(
                "REF-B", PaymentType.DEPOSIT, UUID.randomUUID(), UUID.randomUUID(), null, null,
                new BigDecimal("20"), BigDecimal.ZERO, "INR", null, null);
        assertThat(p1).isNotEqualTo(p2);
        ReflectionTestUtils.setField(p1, "id", id);
        ReflectionTestUtils.setField(p2, "id", id);
        assertThat(p1).isEqualTo(p2).hasSameHashCodeAs(p2);
    }
}

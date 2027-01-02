package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.payflow.payment.domain.IdempotencyKey;
import com.payflow.payment.domain.IdempotencyStatus;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.repository.IdempotencyKeyRepository;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.support.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class PaymentAndIdempotencySchemaIntegrationTest extends AbstractIntegrationTest {

    private static final String HASH_1 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String HASH_2 = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM payments");
    }

    @Test
    void flywayV5AppliedAndPaymentLifecyclePersistsWithJsonbAndOptimisticVersion() {
        Boolean v5Applied = jdbcTemplate.queryForObject(
                "SELECT success FROM flyway_schema_history WHERE version = '5'",
                Boolean.class);
        assertThat(v5Applied).isTrue();

        UUID src = UUID.randomUUID();
        UUID dst = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        Payment payment = paymentRepository.saveAndFlush(new Payment(
                "PAY-IT-001", PaymentType.P2P_TRANSFER, src, dst, null, null,
                new BigDecimal("100.00"), new BigDecimal("2.00"), "INR", src,
                "{\"channel\":\"mobile\"}"));
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.INITIATED);
        assertThat(payment.getVersion()).isEqualTo(0L);

        payment.markPending();
        payment.markProcessing();
        payment.markSucceeded(journalId);
        Payment succeeded = paymentRepository.saveAndFlush(payment);
        assertThat(succeeded.getStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(succeeded.getJournalId()).isEqualTo(journalId);
        assertThat(succeeded.getVersion()).isEqualTo(1L);

        assertThat(paymentRepository.findByExternalRef("PAY-IT-001")).isPresent();
        assertThat(paymentRepository.findByJournalId(journalId)).isPresent();
    }

    @Test
    void paymentsTableEnforcesIntegrityConstraints() {
        UUID src = UUID.randomUUID();
        UUID dst = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, journal_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-DUP-1', 'P2P_TRANSFER', ?, ?, ?, 10.0000, 0.0000, 'INR', 'SUCCEEDED', 0)
                """, src, dst, journalId);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-DUP-1', 'P2P_TRANSFER', ?, ?, 10.0000, 0.0000, 'INR', 'INITIATED', 0)
                """, src, dst))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_payments_external_ref");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, journal_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-DUP-JRN', 'P2P_TRANSFER', ?, ?, ?, 10.0000, 0.0000, 'INR', 'SUCCEEDED', 0)
                """, src, dst, journalId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_payments_journal_id");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-ZERO', 'DEPOSIT', ?, ?, 0.0000, 0.0000, 'INR', 'INITIATED', 0)
                """, src, dst))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_payments_amount_positive");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-NEGFEE', 'DEPOSIT', ?, ?, 10.0000, -0.0100, 'INR', 'INITIATED', 0)
                """, src, dst))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_payments_fee_non_negative");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-BADSTATUS', 'DEPOSIT', ?, ?, 10.0000, 0.0000, 'INR', 'UNKNOWN', 0)
                """, src, dst))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_payments_status");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, journal_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-NO-JRN', 'P2P_TRANSFER', ?, ?, NULL, 10.0000, 0.0000, 'INR', 'SUCCEEDED', 0)
                """, src, dst))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_payments_settled_has_journal");

        UUID selfId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (id, external_ref, payment_type, source_account_id, destination_account_id, original_payment_id, amount, fee_amount, currency, status, version)
                VALUES (?, 'PAY-SELF-REF', 'REFUND', ?, ?, ?, 10.0000, 0.0000, 'INR', 'INITIATED', 0)
                """, selfId, src, dst, selfId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_payments_not_self_ref");

        UUID missingOriginalId = UUID.randomUUID();
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO payments (external_ref, payment_type, source_account_id, destination_account_id, original_payment_id, amount, fee_amount, currency, status, version)
                VALUES ('PAY-MISSING-ORIG', 'REFUND', ?, ?, ?, 10.0000, 0.0000, 'INR', 'INITIATED', 0)
                """, src, dst, missingOriginalId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_payments_original_payment");
    }

    @Test
    void idempotencyKeysEnforceUniqueActorKeyAndJsonbStorage() {
        UUID actorA = UUID.randomUUID();
        UUID actorB = UUID.randomUUID();
        Instant expires = Instant.now().plus(Duration.ofHours(24));

        IdempotencyKey saved = idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                actorA, "idem-key-1", HASH_1, "POST /api/v1/transfers", expires));
        saved.markCompleted(201, "{\"status\":\"SUCCEEDED\"}");
        IdempotencyKey completed = idempotencyKeyRepository.saveAndFlush(saved);
        assertThat(completed.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(completed.getResponseBody()).contains("SUCCEEDED");

        // Duplicate (actor_id, idempotency_key) rejected at DB level
        assertThatThrownBy(() -> idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                actorA, "idem-key-1", HASH_2, "POST /api/v1/transfers", expires)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_idempotency_actor_key");

        // Same key for a different actor succeeds
        IdempotencyKey otherActor = idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                actorB, "idem-key-1", HASH_1, "POST /api/v1/transfers", expires));
        assertThat(otherActor.getId()).isNotEqualTo(completed.getId());

        // Invalid hash format and HTTP status rejected by DB CHECK constraints
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO idempotency_keys (actor_id, idempotency_key, request_hash, endpoint, status, expires_at)
                VALUES (?, 'bad-hash', 'not-hex', 'POST /x', 'IN_PROGRESS', NOW() + INTERVAL '1 day')
                """, actorA))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_idempotency_request_hash_hex");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO idempotency_keys (actor_id, idempotency_key, request_hash, endpoint, status, response_status, expires_at)
                VALUES (?, 'bad-status', ?, 'POST /x', 'COMPLETED', 999, NOW() + INTERVAL '1 day')
                """, actorA, HASH_1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_idempotency_response_status");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO idempotency_keys (actor_id, idempotency_key, request_hash, endpoint, status, expires_at)
                VALUES (?, '   ', ?, 'POST /x', 'IN_PROGRESS', NOW() + INTERVAL '1 day')
                """, actorA, HASH_1))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_idempotency_key_not_blank");

        // Bulk deleteByExpiresAtBefore removes only expired records
        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        Instant now = Instant.now();
        UUID cleanupActor = UUID.randomUUID();
        txTemplate.executeWithoutResult(status -> {
            idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                    cleanupActor, "expired-key", HASH_1, "POST /api/v1/transfers",
                    now.minus(Duration.ofMinutes(5))));
            idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                    cleanupActor, "active-key", HASH_2, "POST /api/v1/transfers",
                    now.plus(Duration.ofHours(1))));

            int deleted = idempotencyKeyRepository.deleteByExpiresAtBefore(now);
            assertThat(deleted).isEqualTo(1);
            assertThat(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(cleanupActor, "expired-key"))
                    .isEmpty();
            assertThat(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(cleanupActor, "active-key"))
                    .isPresent();
        });
    }
}

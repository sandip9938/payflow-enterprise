package com.payflow.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.payment.domain.IdempotencyKey;
import com.payflow.payment.repository.IdempotencyKeyRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T10:00:00Z");
    private static final String HASH_1 = "a".repeat(64);
    private static final String HASH_2 = "b".repeat(64);
    private static final String ENDPOINT = "POST /api/v1/transfers";

    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;

    private RecordingTransactionManager transactionManager;
    private IdempotencyService idempotencyService;

    @BeforeEach
    void setUp() {
        transactionManager = new RecordingTransactionManager();
        idempotencyService = new IdempotencyService(
                idempotencyKeyRepository,
                new IdempotencyProperties(Duration.ofHours(24)),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC),
                transactionManager
        );
    }

    @Test
    void validateKeyAcceptsSafeTokensAndRejectsMissingTooShortTooLongOrInvalidChars() {
        assertThat(idempotencyService.validateKey("  12345678  ")).isEqualTo("12345678");
        assertThat(idempotencyService.validateKey("k".repeat(128))).hasSize(128);
        assertThat(idempotencyService.validateKey("550e8400-e29b-41d4-a716-446655440000"))
                .isEqualTo("550e8400-e29b-41d4-a716-446655440000");

        for (String invalid : new String[]{
                null, "", "   ", "1234567", "k".repeat(129), "bad key spaces", "bad/key@value"
        }) {
            assertThatThrownBy(() -> idempotencyService.validateKey(invalid))
                    .isInstanceOf(InvalidIdempotencyKeyException.class)
                    .satisfies(ex -> {
                        InvalidIdempotencyKeyException ike = (InvalidIdempotencyKeyException) ex;
                        assertThat(ike.getErrorCode()).isEqualTo("INVALID_IDEMPOTENCY_KEY");
                        assertThat(ike.getStatus().value()).isEqualTo(400);
                        if (invalid != null && !invalid.isBlank()) {
                            assertThat(ike.getMessage()).doesNotContain(invalid);
                        }
                    });
        }
    }

    @Test
    void acquireCreatesSlotInRequiresNewTransaction() {
        UUID actorId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        when(idempotencyKeyRepository.saveAndFlush(any(IdempotencyKey.class))).thenAnswer(inv -> {
            IdempotencyKey entity = inv.getArgument(0);
            ReflectionTestUtils.setField(entity, "id", recordId);
            return entity;
        });

        IdempotencyAcquireResult result = idempotencyService.acquire(actorId, "key-12345", ENDPOINT, HASH_1);

        assertThat(result).isEqualTo(new IdempotencyAcquireResult.Acquired(recordId, HASH_1));
        assertThat(transactionManager.recordedDefinitions).hasSize(1);
        assertThat(transactionManager.recordedDefinitions.get(0).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(0).isReadOnly()).isFalse();
    }

    @Test
    void acquireResolvesDuplicateKeyCollisionsInFreshReadOnlyTransaction() {
        UUID actorId = UUID.randomUUID();
        String key = "collision-key-1";
        when(idempotencyKeyRepository.saveAndFlush(any(IdempotencyKey.class))).thenThrow(
                new DataIntegrityViolationException("duplicate key violates unique constraint \"uk_idempotency_actor_key\""));

        // COMPLETED + same hash -> Replay
        IdempotencyKey completed = existing(actorId, key, HASH_1, ENDPOINT);
        completed.markCompleted(201, "{\"paymentId\":\"p-1\"}");
        when(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, key))
                .thenReturn(Optional.of(completed));
        assertThat(idempotencyService.acquire(actorId, key, ENDPOINT, HASH_1))
                .isEqualTo(new IdempotencyAcquireResult.Replay(201, "{\"paymentId\":\"p-1\"}"));

        // Verify read recovery ran in REQUIRES_NEW read-only TX
        assertThat(transactionManager.recordedDefinitions.get(1).getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactionManager.recordedDefinitions.get(1).isReadOnly()).isTrue();

        // Different hash -> 409 IDEMPOTENCY_KEY_REUSED
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, key, ENDPOINT, HASH_2))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // Different endpoint -> 409 IDEMPOTENCY_KEY_REUSED
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, key, "POST /api/v1/payments/deposits", HASH_1))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // IN_PROGRESS -> 409 IDEMPOTENCY_KEY_IN_PROGRESS
        IdempotencyKey inProgress = existing(actorId, key, HASH_1, ENDPOINT);
        when(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, key))
                .thenReturn(Optional.of(inProgress));
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, key, ENDPOINT, HASH_1))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS");

        // FAILED with cached response -> Replay
        IdempotencyKey failedWithBody = existing(actorId, key, HASH_1, ENDPOINT);
        failedWithBody.markFailed(422, "{\"errorCode\":\"INSUFFICIENT_FUNDS\"}");
        when(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, key))
                .thenReturn(Optional.of(failedWithBody));
        assertThat(idempotencyService.acquire(actorId, key, ENDPOINT, HASH_1))
                .isEqualTo(new IdempotencyAcquireResult.Replay(422, "{\"errorCode\":\"INSUFFICIENT_FUNDS\"}"));

        // FAILED without cached status -> 409 IDEMPOTENCY_KEY_FAILED
        IdempotencyKey failedNoStatus = existing(actorId, key, HASH_1, ENDPOINT);
        failedNoStatus.markFailed(null, null);
        when(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, key))
                .thenReturn(Optional.of(failedNoStatus));
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, key, ENDPOINT, HASH_1))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_FAILED");

        // Expired IN_PROGRESS (expiresAt == FIXED_NOW) -> 409 IDEMPOTENCY_KEY_EXPIRED
        IdempotencyKey expiredInProgress = new IdempotencyKey(actorId, key, HASH_1, ENDPOINT, FIXED_NOW);
        ReflectionTestUtils.setField(expiredInProgress, "id", UUID.randomUUID());
        when(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, key))
                .thenReturn(Optional.of(expiredInProgress));
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, key, ENDPOINT, HASH_1))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_EXPIRED");

        // Expired COMPLETED (expiresAt < FIXED_NOW) -> 409 IDEMPOTENCY_KEY_EXPIRED
        IdempotencyKey expiredCompleted = new IdempotencyKey(
                actorId, key, HASH_1, ENDPOINT, FIXED_NOW.minusSeconds(1));
        ReflectionTestUtils.setField(expiredCompleted, "id", UUID.randomUUID());
        expiredCompleted.markCompleted(201, "{\"paymentId\":\"p-old\"}");
        when(idempotencyKeyRepository.findByActorIdAndIdempotencyKey(actorId, key))
                .thenReturn(Optional.of(expiredCompleted));
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, key, ENDPOINT, HASH_1))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_EXPIRED");
    }

    @Test
    void acquireRethrowsUnrelatedConstraintViolationAndLifecycleMethodsHandleMissingRecord() {
        UUID actorId = UUID.randomUUID();
        when(idempotencyKeyRepository.saveAndFlush(any(IdempotencyKey.class)))
                .thenThrow(new DataIntegrityViolationException("violates check constraint \"chk_idempotency_endpoint_not_blank\""));
        assertThatThrownBy(() -> idempotencyService.acquire(actorId, "key-12345", ENDPOINT, HASH_1))
                .isInstanceOf(DataIntegrityViolationException.class);

        UUID missingId = UUID.randomUUID();
        when(idempotencyKeyRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> idempotencyService.markCompleted(missingId, 200, "{}"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> idempotencyService.markFailed(missingId, 422, "{}"))
                .isInstanceOf(ResourceNotFoundException.class);

        when(idempotencyKeyRepository.deleteByExpiresAtBefore(FIXED_NOW)).thenReturn(3);
        assertThat(idempotencyService.purgeExpired()).isEqualTo(3);
        verify(idempotencyKeyRepository).deleteByExpiresAtBefore(FIXED_NOW);
    }

    private static IdempotencyKey existing(UUID actorId, String key, String hash, String endpoint) {
        IdempotencyKey entity = new IdempotencyKey(actorId, key, hash, endpoint, FIXED_NOW.plus(Duration.ofHours(24)));
        ReflectionTestUtils.setField(entity, "id", UUID.randomUUID());
        return entity;
    }

    private static final class RecordingTransactionManager implements PlatformTransactionManager {

        private final List<TransactionDefinition> recordedDefinitions = new ArrayList<>();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            recordedDefinitions.add(definition);
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            // no-op
        }

        @Override
        public void rollback(TransactionStatus status) {
            // no-op
        }
    }
}

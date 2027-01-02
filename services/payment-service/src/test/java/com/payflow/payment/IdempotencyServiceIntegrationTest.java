package com.payflow.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.util.HashUtils;
import com.payflow.payment.domain.IdempotencyKey;
import com.payflow.payment.repository.IdempotencyKeyRepository;
import com.payflow.payment.service.IdempotencyAcquireResult;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.support.AbstractIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class IdempotencyServiceIntegrationTest extends AbstractIntegrationTest {

    private static final String ENDPOINT = "POST /api/v1/transfers";

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM idempotency_keys");
    }

    @Test
    void replaysCompletedResponseForEquivalentCanonicalPayloadAndRejectsMismatch() throws Exception {
        UUID actorA = UUID.randomUUID();
        UUID actorB = UUID.randomUUID();
        String key = "transfer-key-0001";

        String hash1 = HashUtils.canonicalJsonSha256("{\"amount\":100,\"to\":\"bob\"}", objectMapper);
        String equivalentHash = HashUtils.canonicalJsonSha256("{ \"to\": \"bob\", \"amount\": 100 }", objectMapper);
        String differentHash = HashUtils.canonicalJsonSha256("{\"amount\":200,\"to\":\"bob\"}", objectMapper);

        IdempotencyAcquireResult first = idempotencyService.acquire(actorA, key, ENDPOINT, hash1);
        assertThat(first).isInstanceOf(IdempotencyAcquireResult.Acquired.class);
        UUID recordId = ((IdempotencyAcquireResult.Acquired) first).recordId();

        idempotencyService.markCompleted(recordId, 201, "{\"status\":\"SUCCEEDED\",\"amount\":100}");

        // Replay with canonically equivalent payload returns exact cached response
        IdempotencyAcquireResult.Replay replay =
                (IdempotencyAcquireResult.Replay) idempotencyService.acquire(actorA, key, ENDPOINT, equivalentHash);
        assertThat(replay.responseStatus()).isEqualTo(201);
        assertThat(objectMapper.readTree(replay.responseBody()))
                .isEqualTo(objectMapper.readTree("{\"status\":\"SUCCEEDED\",\"amount\":100}"));

        // Same key + different payload returns 409 IDEMPOTENCY_KEY_REUSED
        assertThatThrownBy(() -> idempotencyService.acquire(actorA, key, ENDPOINT, differentHash))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // Same key + same payload on a different endpoint returns 409 IDEMPOTENCY_KEY_REUSED
        assertThatThrownBy(() -> idempotencyService.acquire(actorA, key, "POST /api/v1/payments/deposits", hash1))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_REUSED");

        // Same key for a different actor succeeds independently
        IdempotencyAcquireResult otherActor = idempotencyService.acquire(actorB, key, ENDPOINT, differentHash);
        assertThat(otherActor).isInstanceOf(IdempotencyAcquireResult.Acquired.class);
    }

    @Test
    void concurrentDuplicateAcquireAllowsExactlyOneWinnerAndConflictsOthers() throws Exception {
        UUID actorId = UUID.randomUUID();
        String key = "concurrent-key-001";
        String hash = HashUtils.sha256Hex("{\"amount\":50}");
        int threads = 5;

        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        IdempotencyAcquireResult result = idempotencyService.acquire(actorId, key, ENDPOINT, hash);
                        return result instanceof IdempotencyAcquireResult.Acquired ? "ACQUIRED" : "OTHER";
                    } catch (ConflictException ex) {
                        assertThat(ex.getErrorCode()).isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS");
                        return "IN_PROGRESS";
                    }
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> future : futures) {
                outcomes.add(future.get(10, TimeUnit.SECONDS));
            }

            assertThat(outcomes).containsOnlyOnce("ACQUIRED");
            assertThat(outcomes.stream().filter("IN_PROGRESS"::equals).count()).isEqualTo(threads - 1);
        }

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE actor_id = ? AND idempotency_key = ?",
                Integer.class, actorId, key);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void collisionInsideOuterTransactionDoesNotPoisonOuterTransaction() throws Exception {
        UUID actorId = UUID.randomUUID();
        String key = "outer-tx-key-001";
        String hash = HashUtils.sha256Hex("{\"amount\":75}");

        IdempotencyAcquireResult.Acquired acquired =
                (IdempotencyAcquireResult.Acquired) idempotencyService.acquire(actorId, key, ENDPOINT, hash);
        idempotencyService.markCompleted(acquired.recordId(), 201, "{\"ok\":true}");

        TransactionTemplate outerTx = new TransactionTemplate(transactionManager);
        IdempotencyAcquireResult.Replay replay = outerTx.execute(status -> {
            IdempotencyAcquireResult result = idempotencyService.acquire(actorId, key, ENDPOINT, hash);
            assertThat(status.isRollbackOnly()).isFalse();
            return (IdempotencyAcquireResult.Replay) result;
        });

        assertThat(replay).isNotNull();
        assertThat(replay.responseStatus()).isEqualTo(201);
        assertThat(objectMapper.readTree(replay.responseBody()))
                .isEqualTo(objectMapper.readTree("{\"ok\":true}"));
    }

    @Test
    void markFailedPersistsAcrossOuterRollbackAndPurgeExpiredCleansOnlyOldRows() throws Exception {
        UUID actorId = UUID.randomUUID();
        String key = "failed-key-0001";
        String hash = HashUtils.sha256Hex("{\"amount\":9999}");

        IdempotencyAcquireResult.Acquired acquired =
                (IdempotencyAcquireResult.Acquired) idempotencyService.acquire(actorId, key, ENDPOINT, hash);

        TransactionTemplate outerTx = new TransactionTemplate(transactionManager);
        outerTx.executeWithoutResult(status -> {
            idempotencyService.markFailed(acquired.recordId(), 422, "{\"errorCode\":\"INSUFFICIENT_FUNDS\"}");
            status.setRollbackOnly();
        });

        IdempotencyAcquireResult.Replay replay =
                (IdempotencyAcquireResult.Replay) idempotencyService.acquire(actorId, key, ENDPOINT, hash);
        assertThat(replay.responseStatus()).isEqualTo(422);
        assertThat(objectMapper.readTree(replay.responseBody()))
                .isEqualTo(objectMapper.readTree("{\"errorCode\":\"INSUFFICIENT_FUNDS\"}"));

        // Expired IN_PROGRESS record collides with 409 IDEMPOTENCY_KEY_EXPIRED before purge runs
        UUID expiredActor = UUID.randomUUID();
        String expiredKey = "expired-in-progress-1";
        idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                expiredActor, expiredKey, hash, ENDPOINT, Instant.now().minus(Duration.ofMinutes(1))));
        assertThatThrownBy(() -> idempotencyService.acquire(expiredActor, expiredKey, ENDPOINT, hash))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("IDEMPOTENCY_KEY_EXPIRED");

        // purgeExpired removes only the expired record
        int purged = idempotencyService.purgeExpired();
        assertThat(purged).isEqualTo(1);
        assertThat(idempotencyKeyRepository.existsByActorIdAndIdempotencyKey(actorId, key)).isTrue();
    }
}

package com.payflow.payment.repository;

import com.payflow.payment.domain.IdempotencyKey;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence gateway for scoped API idempotency records.
 */
public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, UUID> {

    Optional<IdempotencyKey> findByActorIdAndIdempotencyKey(UUID actorId, String idempotencyKey);

    boolean existsByActorIdAndIdempotencyKey(UUID actorId, String idempotencyKey);

    int deleteByExpiresAtBefore(Instant cutoff);
}

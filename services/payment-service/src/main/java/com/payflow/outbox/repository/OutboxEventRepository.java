package com.payflow.outbox.repository;

import com.payflow.outbox.domain.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findAllByAggregateIdOrderByCreatedAtAsc(UUID aggregateId);

    @Query(
            value = """
                    SELECT *
                    FROM outbox_events
                    WHERE status IN ('PENDING', 'PROCESSING')
                      AND next_attempt_at <= :now
                    ORDER BY next_attempt_at ASC, created_at ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                    """,
            nativeQuery = true
    )
    List<OutboxEvent> claimDueEvents(@Param("now") Instant now, @Param("batchSize") int batchSize);
}

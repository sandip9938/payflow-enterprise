package com.payflow.outbox.repository;

import com.payflow.outbox.domain.OutboxEvent;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    List<OutboxEvent> findAllByAggregateIdOrderByCreatedAtAsc(UUID aggregateId);
}

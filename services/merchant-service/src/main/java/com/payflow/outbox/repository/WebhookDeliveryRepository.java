package com.payflow.outbox.repository;

import com.payflow.outbox.domain.WebhookDelivery;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, UUID> {

    List<WebhookDelivery> findAllByOutboxEventIdOrderByAttemptNumberAsc(UUID outboxEventId);
}

package com.payflow.outbox.repository;

import com.payflow.outbox.domain.OutboxStatus;
import com.payflow.outbox.domain.WebhookDelivery;
import com.payflow.outbox.domain.WebhookDeliveryStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, UUID> {

    List<WebhookDelivery> findAllByOutboxEventIdOrderByAttemptNumberAsc(UUID outboxEventId);

    @Query(
            value = """
                    SELECT new com.payflow.outbox.repository.WebhookDeliveryRepository$DeliveryProjection(
                        d.id,
                        d.outboxEventId,
                        d.webhookEndpointId,
                        ep.url,
                        e.eventType,
                        d.attemptNumber,
                        d.httpStatus,
                        d.responseSnippet,
                        d.status,
                        e.status,
                        e.nextAttemptAt,
                        d.deliveredAt
                    )
                    FROM WebhookDelivery d
                    JOIN OutboxEvent e ON e.id = d.outboxEventId
                    JOIN WebhookEndpoint ep ON ep.id = d.webhookEndpointId
                    WHERE ep.merchantId = :merchantId
                      AND (:webhookId IS NULL OR d.webhookEndpointId = :webhookId)
                      AND (:filterStatus IS NULL
                           OR (:filterStatus = 'DELIVERED' AND d.status = com.payflow.outbox.domain.WebhookDeliveryStatus.DELIVERED)
                           OR (:filterStatus = 'RETRY' AND d.status = com.payflow.outbox.domain.WebhookDeliveryStatus.FAILED AND e.status <> com.payflow.outbox.domain.OutboxStatus.FAILED_PERMANENT)
                           OR (:filterStatus = 'FAILED_PERMANENT' AND d.status = com.payflow.outbox.domain.WebhookDeliveryStatus.FAILED AND e.status = com.payflow.outbox.domain.OutboxStatus.FAILED_PERMANENT))
                    ORDER BY d.deliveredAt DESC, d.attemptNumber DESC, d.id DESC
                    """,
            countQuery = """
                    SELECT COUNT(d)
                    FROM WebhookDelivery d
                    JOIN OutboxEvent e ON e.id = d.outboxEventId
                    JOIN WebhookEndpoint ep ON ep.id = d.webhookEndpointId
                    WHERE ep.merchantId = :merchantId
                      AND (:webhookId IS NULL OR d.webhookEndpointId = :webhookId)
                      AND (:filterStatus IS NULL
                           OR (:filterStatus = 'DELIVERED' AND d.status = com.payflow.outbox.domain.WebhookDeliveryStatus.DELIVERED)
                           OR (:filterStatus = 'RETRY' AND d.status = com.payflow.outbox.domain.WebhookDeliveryStatus.FAILED AND e.status <> com.payflow.outbox.domain.OutboxStatus.FAILED_PERMANENT)
                           OR (:filterStatus = 'FAILED_PERMANENT' AND d.status = com.payflow.outbox.domain.WebhookDeliveryStatus.FAILED AND e.status = com.payflow.outbox.domain.OutboxStatus.FAILED_PERMANENT))
                    """
    )
    Page<DeliveryProjection> findMerchantDeliveries(
            @Param("merchantId") UUID merchantId,
            @Param("webhookId") UUID webhookId,
            @Param("filterStatus") String filterStatus,
            Pageable pageable
    );

    record DeliveryProjection(
            UUID id,
            UUID outboxEventId,
            UUID webhookEndpointId,
            String endpointUrl,
            String eventType,
            int attemptNumber,
            Integer httpStatus,
            String responseSnippet,
            WebhookDeliveryStatus rawStatus,
            OutboxStatus outboxStatus,
            Instant nextAttemptAt,
            Instant deliveredAt
    ) {
    }
}

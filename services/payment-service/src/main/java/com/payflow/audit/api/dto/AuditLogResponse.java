package com.payflow.audit.api.dto;

import com.payflow.risk.domain.AuditLog;
import java.time.Instant;
import java.util.UUID;

public record AuditLogResponse(
        UUID id,
        UUID actorUserId,
        String actorRole,
        String action,
        String entityType,
        UUID entityId,
        String correlationId,
        String ipAddress,
        String metadata,
        Instant createdAt
) {

    public static AuditLogResponse from(AuditLog log) {
        return new AuditLogResponse(
                log.getId(),
                log.getActorUserId(),
                log.getActorRole(),
                log.getAction(),
                log.getEntityType(),
                log.getEntityId(),
                log.getCorrelationId(),
                log.getIpAddress(),
                log.getMetadata(),
                log.getCreatedAt()
        );
    }
}

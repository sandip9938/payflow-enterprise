package com.payflow.audit.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.payflow.audit.api.dto.AuditLogResponse;
import com.payflow.audit.service.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal S2S ingestion endpoint allowing sibling services ({@code identity-kyc-service},
 * {@code wallet-ledger-service}, {@code merchant-service}) to persist masked audit logs into the
 * central {@code audit_logs} compliance table. Protected by {@code X-Internal-Service-Token}.
 */
@RestController
@RequestMapping("/internal/v1/audit-logs")
public class InternalAuditLogController {

    private final AuditService auditService;

    public InternalAuditLogController(AuditService auditService) {
        this.auditService = Objects.requireNonNull(auditService, "auditService must not be null");
    }

    @PostMapping
    public ResponseEntity<AuditLogResponse> record(@Valid @RequestBody RecordAuditLogRequest request) {
        var saved = auditService.recordFromJson(
                request.actorUserId(),
                request.actorRole(),
                request.action(),
                request.entityType(),
                request.entityId(),
                request.correlationId(),
                request.ipAddress(),
                request.metadata()
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AuditLogResponse.from(saved));
    }

    public record RecordAuditLogRequest(
            UUID actorUserId,
            @Size(max = 64) String actorRole,
            @NotBlank @Size(max = 100) String action,
            @NotBlank @Size(max = 64) String entityType,
            UUID entityId,
            @Size(max = 128) String correlationId,
            @Size(max = 64) String ipAddress,
            JsonNode metadata
    ) {
    }
}

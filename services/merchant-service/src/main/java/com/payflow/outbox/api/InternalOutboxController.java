package com.payflow.outbox.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal ingestion endpoint allowing {@code payment-service} to relay committed merchant-facing
 * outbox events idempotently into {@code merchant-service}'s outbox table for webhook dispatch.
 */
@RestController
@RequestMapping("/internal/v1/outbox")
public class InternalOutboxController {

    private static final String INSERT_IDEMPOTENT_SQL = """
            INSERT INTO outbox_events (
                id, aggregate_type, aggregate_id, event_type, payload,
                status, attempts, next_attempt_at, created_at
            ) VALUES (?, ?, ?, ?, CAST(? AS jsonb), 'PENDING', 0, NOW(), ?)
            ON CONFLICT (id) DO NOTHING
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public InternalOutboxController(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @PostMapping("/events")
    public ResponseEntity<IngestOutboxEventResponse> ingest(@Valid @RequestBody IngestOutboxEventRequest request) {
        if (request.payload().isNull() || request.payload().isMissingNode()) {
            throw new BusinessRuleException("INVALID_OUTBOX_PAYLOAD", "Outbox payload must not be null.");
        }
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(request.payload());
        } catch (JsonProcessingException ex) {
            throw new BusinessRuleException("INVALID_OUTBOX_PAYLOAD", "Outbox payload is not valid JSON.");
        }

        Instant createdAt = request.createdAt() != null ? request.createdAt() : Instant.now();
        int inserted = jdbcTemplate.update(
                INSERT_IDEMPOTENT_SQL,
                request.id(),
                request.aggregateType().trim(),
                request.aggregateId(),
                request.eventType().trim(),
                payloadJson,
                Timestamp.from(createdAt)
        );
        if (inserted == 0) {
            return ResponseEntity.ok(new IngestOutboxEventResponse(request.id(), true));
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new IngestOutboxEventResponse(request.id(), false));
    }

    public record IngestOutboxEventRequest(
            @NotNull UUID id,
            @NotBlank @Size(max = 64) String aggregateType,
            @NotNull UUID aggregateId,
            @NotBlank @Size(max = 80) String eventType,
            @NotNull JsonNode payload,
            Instant createdAt
    ) {
    }

    public record IngestOutboxEventResponse(UUID id, boolean duplicate) {
    }
}

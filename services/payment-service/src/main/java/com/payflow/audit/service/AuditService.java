package com.payflow.audit.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.audit.api.dto.AuditLogResponse;
import com.payflow.common.audit.AuditMetadataMasker;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.common.web.PagedResponse;
import com.payflow.risk.domain.AuditLog;
import com.payflow.risk.repository.AuditLogRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes immutable, secret-masked compliance entries to {@code audit_logs} with MDC
 * {@code correlationId}, and exposes read-only paginated querying for Admins and Auditors.
 */
@Service
public class AuditService {

    public static final int MAX_PAGE_SIZE = 100;
    private static final Sort DEFAULT_SORT = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id")
    );

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AuditService(
            AuditLogRepository auditLogRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.auditLogRepository = Objects.requireNonNull(auditLogRepository, "auditLogRepository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public AuditLog record(
            UUID actorUserId,
            String actorRole,
            String action,
            String entityType,
            UUID entityId,
            String ipAddress,
            Map<String, ?> metadata
    ) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        return recordWithCorrelation(
                actorUserId, actorRole, action, entityType, entityId, correlationId, ipAddress,
                serialize(AuditMetadataMasker.maskMap(metadata)));
    }

    @Transactional
    public AuditLog recordFromJson(
            UUID actorUserId,
            String actorRole,
            String action,
            String entityType,
            UUID entityId,
            String correlationId,
            String ipAddress,
            JsonNode metadata
    ) {
        String effectiveCorrelation = (correlationId != null && !correlationId.isBlank())
                ? correlationId.trim()
                : MDC.get(CorrelationIdFilter.MDC_KEY);
        String maskedJson = (metadata == null || metadata.isNull() || metadata.isMissingNode())
                ? null
                : serialize(AuditMetadataMasker.maskJson(metadata));
        return recordWithCorrelation(
                actorUserId, actorRole, action, entityType, entityId, effectiveCorrelation, ipAddress, maskedJson);
    }

    private AuditLog recordWithCorrelation(
            UUID actorUserId,
            String actorRole,
            String action,
            String entityType,
            UUID entityId,
            String correlationId,
            String ipAddress,
            String metadataJson
    ) {
        return auditLogRepository.saveAndFlush(new AuditLog(
                actorUserId,
                actorRole,
                action,
                entityType,
                entityId,
                correlationId,
                ipAddress,
                metadataJson,
                Instant.now(clock)
        ));
    }

    @Transactional(readOnly = true)
    public PagedResponse<AuditLogResponse> listLogs(
            String action,
            String entityType,
            UUID entityId,
            UUID actorUserId,
            String correlationId,
            Instant from,
            Instant to,
            int page,
            int size
    ) {
        if (page < 0) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page index must be zero or greater.");
        }
        if (size < 1) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page size must be at least 1.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessRuleException(
                    "INVALID_DATE_RANGE",
                    "Invalid Date Range",
                    "Query parameter 'from' must not be after 'to'."
            );
        }

        int effectiveSize = Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(page, effectiveSize, DEFAULT_SORT);

        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (action != null && !action.isBlank()) {
                predicates.add(cb.equal(root.get("action"), action.trim()));
            }
            if (entityType != null && !entityType.isBlank()) {
                predicates.add(cb.equal(root.get("entityType"), entityType.trim()));
            }
            if (entityId != null) {
                predicates.add(cb.equal(root.get("entityId"), entityId));
            }
            if (actorUserId != null) {
                predicates.add(cb.equal(root.get("actorUserId"), actorUserId));
            }
            if (correlationId != null && !correlationId.isBlank()) {
                predicates.add(cb.equal(root.get("correlationId"), correlationId.trim()));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<AuditLogResponse> result = auditLogRepository.findAll(spec, pageable)
                .map(AuditLogResponse::from);
        return PagedResponse.from(result);
    }

    private String serialize(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map && map.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit log metadata", ex);
        }
    }
}

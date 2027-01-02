package com.payflow.risk.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.common.web.PagedResponse;
import com.payflow.risk.api.dto.ResolveRiskAlertRequest;
import com.payflow.risk.api.dto.RiskAlertResponse;
import com.payflow.risk.domain.AuditLog;
import com.payflow.risk.domain.RiskAlert;
import com.payflow.risk.domain.RiskAlertStatus;
import com.payflow.risk.domain.RiskSeverity;
import com.payflow.risk.repository.AuditLogRepository;
import com.payflow.risk.repository.RiskAlertRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages listing and Admin resolution of {@code risk_alerts}, writing an immutable
 * {@code audit_logs} row on every resolution.
 */
@Service
public class RiskAlertService {

    public static final int MAX_PAGE_SIZE = 100;
    private static final Sort DEFAULT_SORT = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id")
    );
    private static final Logger log = LoggerFactory.getLogger(RiskAlertService.class);

    private final RiskAlertRepository riskAlertRepository;
    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RiskAlertService(
            RiskAlertRepository riskAlertRepository,
            AuditLogRepository auditLogRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.riskAlertRepository = Objects.requireNonNull(riskAlertRepository, "riskAlertRepository must not be null");
        this.auditLogRepository = Objects.requireNonNull(auditLogRepository, "auditLogRepository must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(readOnly = true)
    public PagedResponse<RiskAlertResponse> listAlerts(
            RiskAlertStatus status,
            RiskSeverity severity,
            UUID userId,
            String ruleCode,
            int page,
            int size
    ) {
        if (page < 0) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page index must be zero or greater.");
        }
        if (size < 1) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page size must be at least 1.");
        }
        int effectiveSize = Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(page, effectiveSize, DEFAULT_SORT);

        Specification<RiskAlert> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (severity != null) {
                predicates.add(cb.equal(root.get("severity"), severity));
            }
            if (userId != null) {
                predicates.add(cb.equal(root.get("userId"), userId));
            }
            if (ruleCode != null && !ruleCode.isBlank()) {
                predicates.add(cb.equal(root.get("ruleCode"), ruleCode.trim()));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<RiskAlertResponse> result = riskAlertRepository.findAll(spec, pageable)
                .map(RiskAlertResponse::from);
        return PagedResponse.from(result);
    }

    @Transactional
    public RiskAlertResponse resolveAlert(
            UUID alertId,
            UUID adminUserId,
            ResolveRiskAlertRequest request
    ) {
        Objects.requireNonNull(alertId, "alertId must not be null");
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        RiskAlert alert = riskAlertRepository.findByIdForUpdate(alertId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "RISK_ALERT_NOT_FOUND",
                        "Risk alert " + alertId + " was not found."
                ));

        Instant now = Instant.now(clock);
        alert.resolve(request.status(), adminUserId, now);
        RiskAlert saved = riskAlertRepository.saveAndFlush(alert);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("ruleCode", saved.getRuleCode());
        metadata.put("severity", saved.getSeverity().name());
        metadata.put("newStatus", saved.getStatus().name());
        metadata.put("subjectUserId", saved.getUserId().toString());
        if (request.note() != null && !request.note().isBlank()) {
            metadata.put("note", request.note().trim());
        }
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        auditLogRepository.saveAndFlush(new AuditLog(
                adminUserId,
                "ROLE_ADMIN",
                "RISK_ALERT_RESOLVED",
                "RISK_ALERT",
                saved.getId(),
                correlationId,
                null,
                serialize(metadata),
                now
        ));

        log.info("Risk alert resolved [alertId={}, ruleCode={}, status={}, reviewedBy={}]",
                saved.getId(), saved.getRuleCode(), saved.getStatus(), adminUserId);
        return RiskAlertResponse.from(saved);
    }

    private String serialize(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit log metadata", ex);
        }
    }
}

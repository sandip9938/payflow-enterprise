package com.payflow.merchant.integration;

import com.payflow.common.audit.AuditMetadataMasker;
import com.payflow.common.web.CorrelationIdFilter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Best-effort internal client forwarding masked audit events from {@code merchant-service}
 * to {@code payment-service}'s central {@code audit_logs} store.
 */
@Component
public class MerchantAuditClient {

    private static final Logger log = LoggerFactory.getLogger(MerchantAuditClient.class);

    private final RestClient paymentRestClient;
    private final InternalClientProperties properties;
    private final boolean enabled;

    public MerchantAuditClient(
            @Qualifier("paymentRestClient") RestClient paymentRestClient,
            InternalClientProperties properties,
            @Value("${payflow.audit.enabled:true}") boolean enabled
    ) {
        this.paymentRestClient = Objects.requireNonNull(paymentRestClient, "paymentRestClient must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.enabled = enabled;
    }

    public void record(
            UUID actorUserId,
            String actorRole,
            String action,
            String entityType,
            UUID entityId,
            Map<String, ?> metadata
    ) {
        if (!enabled) {
            return;
        }
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("actorUserId", actorUserId);
        body.put("actorRole", actorRole);
        body.put("action", action);
        body.put("entityType", entityType);
        body.put("entityId", entityId);
        body.put("correlationId", correlationId);
        body.put("metadata", AuditMetadataMasker.maskMap(metadata));
        try {
            RestClient.RequestBodySpec req = paymentRestClient.post()
                    .uri("internal/v1/audit-logs")
                    .contentType(MediaType.APPLICATION_JSON);
            InternalClientSupport.applyHeaders(req, properties.internalServiceToken());
            req.body(body).retrieve().toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Failed to forward audit log [action={}, entityId={}, correlationId={}, error={}]",
                    action, entityId, correlationId, ex.getClass().getSimpleName());
        }
    }
}

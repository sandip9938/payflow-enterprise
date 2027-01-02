package com.payflow.account.service;

import com.payflow.common.audit.AuditMetadataMasker;
import com.payflow.common.web.CorrelationIdFilter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Best-effort internal client forwarding masked audit events from {@code wallet-ledger-service}
 * to {@code payment-service}'s central {@code audit_logs} store.
 */
@Component
public class AccountAuditClient {

    private static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";
    private static final Logger log = LoggerFactory.getLogger(AccountAuditClient.class);

    private final RestClient restClient;
    private final String internalToken;
    private final boolean enabled;

    public AccountAuditClient(
            @Value("${payflow.audit.payment-base-url:http://127.0.0.1:8083}") String baseUrl,
            @Value("${payflow.internal.service-token}") String internalToken,
            @Value("${payflow.audit.enabled:true}") boolean enabled
    ) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(3000);
        String normalized = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.restClient = RestClient.builder().baseUrl(normalized).requestFactory(factory).build();
        this.internalToken = internalToken;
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
            RestClient.RequestBodySpec req = restClient.post()
                    .uri("internal/v1/audit-logs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(INTERNAL_TOKEN_HEADER, internalToken);
            if (correlationId != null && !correlationId.isBlank()) {
                req.header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId);
            }
            req.body(body).retrieve().toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Failed to forward audit log [action={}, entityId={}, correlationId={}, error={}]",
                    action, entityId, correlationId, ex.getClass().getSimpleName());
        }
    }
}

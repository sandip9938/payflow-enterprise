package com.payflow.risk.repository;

import com.payflow.risk.domain.AuditLog;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/**
 * Append-only repository for immutable {@code audit_logs} entries (no update or delete methods).
 */
public interface AuditLogRepository extends Repository<AuditLog, UUID> {

    AuditLog saveAndFlush(AuditLog auditLog);
}

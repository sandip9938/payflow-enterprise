package com.payflow.risk.repository;

import com.payflow.risk.domain.AuditLog;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.repository.Repository;

/**
 * Append-only repository for immutable {@code audit_logs} entries (no update or delete methods).
 */
public interface AuditLogRepository extends Repository<AuditLog, UUID>, JpaSpecificationExecutor<AuditLog> {

    AuditLog saveAndFlush(AuditLog auditLog);
}

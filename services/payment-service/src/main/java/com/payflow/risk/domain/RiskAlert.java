package com.payflow.risk.domain;

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.type.SqlTypes;

/**
 * Velocity or limit-breach alert persisted for Admin review and Auditor inspection.
 */
@Entity
@Table(name = "risk_alerts")
public class RiskAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "payment_id", updatable = false)
    private UUID paymentId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "rule_code", nullable = false, length = 64, updatable = false)
    private String ruleCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 16, updatable = false)
    private RiskSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private RiskAlertStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", columnDefinition = "jsonb", updatable = false)
    private String details;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RiskAlert() {
        // Required by JPA
    }

    public RiskAlert(
            UUID paymentId,
            UUID userId,
            String ruleCode,
            RiskSeverity severity,
            String details,
            Instant createdAt
    ) {
        if (ruleCode == null || ruleCode.isBlank()) {
            throw new IllegalArgumentException("ruleCode must not be blank");
        }
        this.paymentId = paymentId;
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.ruleCode = ruleCode.trim();
        this.severity = Objects.requireNonNull(severity, "severity must not be null");
        this.status = RiskAlertStatus.OPEN;
        this.details = details;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    /**
     * Resolves an {@code OPEN} alert to {@code RESOLVED_SAFE} or {@code CONFIRMED_FRAUD}.
     */
    public void resolve(RiskAlertStatus newStatus, UUID adminUserId, Instant now) {
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (newStatus == null || newStatus == RiskAlertStatus.OPEN) {
            throw new BusinessRuleException(
                    "INVALID_RISK_ALERT_STATUS",
                    "Invalid Risk Alert Status",
                    "Risk alerts can only be resolved to RESOLVED_SAFE or CONFIRMED_FRAUD."
            );
        }
        if (this.status != RiskAlertStatus.OPEN) {
            throw new ConflictException(
                    "RISK_ALERT_ALREADY_RESOLVED",
                    "Risk Alert Already Resolved",
                    "Risk alert is already resolved with status " + this.status + "."
            );
        }
        this.status = newStatus;
        this.reviewedBy = adminUserId;
        this.reviewedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getRuleCode() {
        return ruleCode;
    }

    public RiskSeverity getSeverity() {
        return severity;
    }

    public RiskAlertStatus getStatus() {
        return status;
    }

    public String getDetails() {
        return details;
    }

    public UUID getReviewedBy() {
        return reviewedBy;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null) {
            return false;
        }
        Class<?> oClass = o instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass() : o.getClass();
        Class<?> tClass = this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass() : this.getClass();
        if (tClass != oClass) {
            return false;
        }
        RiskAlert other = (RiskAlert) o;
        return getId() != null && Objects.equals(getId(), other.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass().hashCode() : getClass().hashCode();
    }
}

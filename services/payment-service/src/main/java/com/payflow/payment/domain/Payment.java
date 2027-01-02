package com.payflow.payment.domain;

import com.payflow.common.persistence.BaseEntity;
import com.payflow.common.util.MoneyUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.type.SqlTypes;

/**
 * Business-level payment lifecycle entity mapped to {@code payments}.
 * Strictly separates workflow state transitions from immutable accounting entries in
 * {@code wallet-ledger-service}.
 */
@Entity
@Table(
        name = "payments",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_payments_external_ref", columnNames = "external_ref"),
                @UniqueConstraint(name = "uk_payments_journal_id", columnNames = "journal_id")
        }
)
public class Payment extends BaseEntity {

    public static final int MAX_EXTERNAL_REF_LENGTH = 64;
    public static final int MAX_FAILURE_REASON_LENGTH = 500;
    private static final Pattern ISO_CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "external_ref", nullable = false, length = MAX_EXTERNAL_REF_LENGTH, updatable = false)
    private String externalRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_type", nullable = false, length = 32, updatable = false)
    private PaymentType paymentType;

    @Column(name = "source_account_id", nullable = false, updatable = false)
    private UUID sourceAccountId;

    @Column(name = "destination_account_id", nullable = false, updatable = false)
    private UUID destinationAccountId;

    @Column(name = "merchant_id", updatable = false)
    private UUID merchantId;

    @Column(name = "journal_id")
    private UUID journalId;

    @Column(name = "original_payment_id", updatable = false)
    private UUID originalPaymentId;

    @Column(name = "amount", nullable = false, precision = MoneyUtils.MAX_PRECISION, scale = MoneyUtils.SCALE, updatable = false)
    private BigDecimal amount;

    @Column(name = "fee_amount", nullable = false, precision = MoneyUtils.MAX_PRECISION, scale = MoneyUtils.SCALE, updatable = false)
    private BigDecimal feeAmount;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PaymentStatus status;

    @Column(name = "failure_reason", length = MAX_FAILURE_REASON_LENGTH)
    private String failureReason;

    @Column(name = "initiated_by", updatable = false)
    private UUID initiatedBy;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", columnDefinition = "jsonb")
    private String metadata;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Payment() {
        // Required by JPA
    }

    public Payment(
            String externalRef,
            PaymentType paymentType,
            UUID sourceAccountId,
            UUID destinationAccountId,
            UUID merchantId,
            UUID originalPaymentId,
            BigDecimal amount,
            BigDecimal feeAmount,
            String currency,
            UUID initiatedBy,
            String metadata
    ) {
        this.externalRef = requireExternalRef(externalRef);
        this.paymentType = Objects.requireNonNull(paymentType, "paymentType must not be null");
        this.sourceAccountId = Objects.requireNonNull(sourceAccountId, "sourceAccountId must not be null");
        this.destinationAccountId = Objects.requireNonNull(
                destinationAccountId, "destinationAccountId must not be null");
        this.merchantId = merchantId;
        this.originalPaymentId = originalPaymentId;
        this.amount = MoneyUtils.requirePositive(amount, "amount");
        this.feeAmount = MoneyUtils.requireNonNegative(feeAmount, "feeAmount");
        this.currency = normalizeCurrency(currency);
        this.status = PaymentStatus.INITIATED;
        this.initiatedBy = initiatedBy;
        this.metadata = metadata;
    }

    /**
     * Validates and normalizes a 3-letter uppercase ISO-4217 currency code.
     */
    public static String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        String normalized = currency.trim().toUpperCase(Locale.ROOT);
        if (!ISO_CURRENCY_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("currency must be a 3-letter uppercase ISO code");
        }
        return normalized;
    }

    /**
     * Transitions the payment status via {@link PaymentStatus#requireTransitionTo(PaymentStatus)}.
     * Callers must use the semantic {@code mark*} lifecycle methods (for example,
     * {@link #markSucceeded(UUID)} requires a non-null {@code journalId}).
     */
    private void transitionTo(PaymentStatus nextStatus) {
        this.status = this.status.requireTransitionTo(nextStatus);
    }

    public void markPending() {
        transitionTo(PaymentStatus.PENDING);
    }

    public void markProcessing() {
        transitionTo(PaymentStatus.PROCESSING);
    }

    public void markSucceeded(UUID journalId) {
        Objects.requireNonNull(journalId, "journalId must not be null");
        transitionTo(PaymentStatus.SUCCEEDED);
        this.journalId = journalId;
        this.failureReason = null;
    }

    public void markFailed(String reason) {
        String normalized = normalizeFailureReason(reason);
        transitionTo(PaymentStatus.FAILED);
        this.failureReason = normalized;
    }

    public void markPartiallyRefunded() {
        transitionTo(PaymentStatus.PARTIALLY_REFUNDED);
    }

    public void markRefunded() {
        transitionTo(PaymentStatus.REFUNDED);
    }

    public void markReversed() {
        transitionTo(PaymentStatus.REVERSED);
    }

    public UUID getId() {
        return id;
    }

    public String getExternalRef() {
        return externalRef;
    }

    public PaymentType getPaymentType() {
        return paymentType;
    }

    public UUID getSourceAccountId() {
        return sourceAccountId;
    }

    public UUID getDestinationAccountId() {
        return destinationAccountId;
    }

    public UUID getMerchantId() {
        return merchantId;
    }

    public UUID getJournalId() {
        return journalId;
    }

    public UUID getOriginalPaymentId() {
        return originalPaymentId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getFeeAmount() {
        return feeAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public UUID getInitiatedBy() {
        return initiatedBy;
    }

    public String getMetadata() {
        return metadata;
    }

    public Long getVersion() {
        return version;
    }

    private static String requireExternalRef(String externalRef) {
        if (externalRef == null || externalRef.isBlank()) {
            throw new IllegalArgumentException("externalRef must not be blank");
        }
        String trimmed = externalRef.trim();
        if (trimmed.length() > MAX_EXTERNAL_REF_LENGTH) {
            throw new IllegalArgumentException(
                    "externalRef must not exceed " + MAX_EXTERNAL_REF_LENGTH + " characters");
        }
        return trimmed;
    }

    private static String normalizeFailureReason(String failureReason) {
        if (failureReason == null || failureReason.isBlank()) {
            return null;
        }
        String trimmed = failureReason.trim();
        if (trimmed.length() > MAX_FAILURE_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    "failureReason must not exceed " + MAX_FAILURE_REASON_LENGTH + " characters");
        }
        return trimmed;
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null) {
            return false;
        }
        Class<?> oEffectiveClass = o instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass()
                : o.getClass();
        Class<?> thisEffectiveClass = this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass()
                : this.getClass();
        if (thisEffectiveClass != oEffectiveClass) {
            return false;
        }
        Payment other = (Payment) o;
        return getId() != null && Objects.equals(getId(), other.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass().hashCode()
                : getClass().hashCode();
    }

    @Override
    public String toString() {
        return "Payment{id=" + id
                + ", externalRef='" + externalRef + '\''
                + ", paymentType=" + paymentType
                + ", currency='" + currency + '\''
                + ", status=" + status
                + ", version=" + version
                + '}';
    }
}

package com.payflow.merchant.domain;

import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.InvalidStateTransitionException;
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
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.proxy.HibernateProxy;

/**
 * Merchant settlement payout aggregate mapped to {@code settlement_payouts}.
 *
 * <p>The {@code paymentId} column stores the posted {@code SETTLEMENT} ledger journal ID so a
 * subsequent rejection can link its compensating {@code REVERSAL} journal via
 * {@code original_journal_id} without altering {@code V6}.</p>
 */
@Entity
@Table(name = "settlement_payouts")
public class SettlementPayout extends BaseEntity {

    public static final int MAX_BANK_REFERENCE_LENGTH = 128;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private UUID merchantId;

    @Column(name = "source_account_id", nullable = false, updatable = false)
    private UUID sourceAccountId;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "amount", nullable = false, precision = MoneyUtils.MAX_PRECISION, scale = MoneyUtils.SCALE, updatable = false)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "bank_reference", length = MAX_BANK_REFERENCE_LENGTH)
    private String bankReference;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private SettlementStatus status;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reference_code", length = 64, updatable = false)
    private String referenceCode;

    @Column(name = "request_hash", length = 64, updatable = false)
    private String requestHash;

    @Column(name = "reversal_pending", nullable = false)
    private boolean reversalPending;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected SettlementPayout() {
        // Required by JPA
    }

    public SettlementPayout(UUID merchantId, UUID sourceAccountId, BigDecimal amount, String currency) {
        this(merchantId, sourceAccountId, amount, currency, null);
    }

    public SettlementPayout(
            UUID merchantId,
            UUID sourceAccountId,
            BigDecimal amount,
            String currency,
            String bankReference
    ) {
        this.merchantId = Objects.requireNonNull(merchantId, "merchantId must not be null");
        this.sourceAccountId = Objects.requireNonNull(sourceAccountId, "sourceAccountId must not be null");
        this.amount = MoneyUtils.requirePositive(amount, "amount");
        this.currency = Merchant.normalizeCurrency(currency);
        this.bankReference = normalizeBankReference(bankReference);
        this.status = SettlementStatus.REQUESTED;
    }

    public void attachJournalId(UUID journalId) {
        this.paymentId = Objects.requireNonNull(journalId, "journalId must not be null");
    }

    public void attachIdempotencyMetadata(String referenceCode, String requestHash) {
        this.referenceCode = Objects.requireNonNull(referenceCode, "referenceCode must not be null");
        this.requestHash = Objects.requireNonNull(requestHash, "requestHash must not be null");
    }

    public void markReversalPending() {
        if (!canReject()) {
            throw invalidTransition(SettlementStatus.REJECTED);
        }
        this.reversalPending = true;
    }

    public void approve(UUID adminUserId) {
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        ensureNoReversalInProgress();
        if (this.status != SettlementStatus.REQUESTED) {
            throw invalidTransition(SettlementStatus.APPROVED);
        }
        this.status = SettlementStatus.APPROVED;
        this.reviewedBy = adminUserId;
    }

    public void markPaid(UUID adminUserId, String bankReference) {
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        ensureNoReversalInProgress();
        if (this.status != SettlementStatus.REQUESTED && this.status != SettlementStatus.APPROVED) {
            throw invalidTransition(SettlementStatus.PAID);
        }
        String normalized = normalizeBankReference(bankReference);
        if (normalized != null) {
            this.bankReference = normalized;
        }
        this.status = SettlementStatus.PAID;
        this.reviewedBy = adminUserId;
    }

    public void reject(UUID adminUserId) {
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        if (this.status != SettlementStatus.REQUESTED && this.status != SettlementStatus.APPROVED) {
            throw invalidTransition(SettlementStatus.REJECTED);
        }
        this.status = SettlementStatus.REJECTED;
        this.reversalPending = false;
        this.reviewedBy = adminUserId;
    }

    private void ensureNoReversalInProgress() {
        if (this.reversalPending) {
            throw new ConflictException(
                    "SETTLEMENT_REVERSAL_IN_PROGRESS",
                    "Settlement Reversal In Progress",
                    "A rejection reversal is currently in progress for this settlement payout."
            );
        }
    }

    public boolean canReject() {
        return this.status == SettlementStatus.REQUESTED || this.status == SettlementStatus.APPROVED;
    }

    private InvalidStateTransitionException invalidTransition(SettlementStatus target) {
        return new InvalidStateTransitionException(
                "INVALID_SETTLEMENT_STATUS_TRANSITION",
                "Invalid Settlement Status Transition",
                "Cannot transition settlement payout from " + this.status + " to " + target + "."
        );
    }

    private static String normalizeBankReference(String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String trimmed = ref.trim();
        if (trimmed.length() > MAX_BANK_REFERENCE_LENGTH) {
            throw new IllegalArgumentException(
                    "bankReference must not exceed " + MAX_BANK_REFERENCE_LENGTH + " characters");
        }
        return trimmed;
    }

    public UUID getId() {
        return id;
    }

    public UUID getMerchantId() {
        return merchantId;
    }

    public UUID getSourceAccountId() {
        return sourceAccountId;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getBankReference() {
        return bankReference;
    }

    public SettlementStatus getStatus() {
        return status;
    }

    public UUID getReviewedBy() {
        return reviewedBy;
    }

    public String getReferenceCode() {
        return referenceCode;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public boolean isReversalPending() {
        return reversalPending;
    }

    public Long getVersion() {
        return version;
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
        SettlementPayout other = (SettlementPayout) o;
        return getId() != null && Objects.equals(getId(), other.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass().hashCode() : getClass().hashCode();
    }
}

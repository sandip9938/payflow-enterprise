package com.payflow.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.annotations.Immutable;
import org.hibernate.proxy.HibernateProxy;

/**
 * Immutable double-entry journal header mapped to {@code journal_transactions}.
 * Groups two or more balanced {@link LedgerEntry} rows that sum to zero net movement.
 */
@Entity
@Immutable
@Table(
        name = "journal_transactions",
        uniqueConstraints = @UniqueConstraint(name = "uk_journal_transactions_reference_code", columnNames = "reference_code")
)
public class JournalTransaction {

    public static final int MAX_REFERENCE_CODE_LENGTH = 64;
    public static final int MAX_DESCRIPTION_LENGTH = 500;
    private static final Pattern ISO_CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "reference_code", nullable = false, length = MAX_REFERENCE_CODE_LENGTH, updatable = false)
    private String referenceCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "tx_type", nullable = false, length = 32, updatable = false)
    private JournalTxType txType;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "description", length = MAX_DESCRIPTION_LENGTH, updatable = false)
    private String description;

    @Column(name = "original_journal_id", updatable = false)
    private UUID originalJournalId;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected JournalTransaction() {
        // Required by JPA
    }

    public JournalTransaction(
            String referenceCode,
            JournalTxType txType,
            String currency,
            String description,
            UUID originalJournalId,
            UUID createdBy,
            Instant createdAt
    ) {
        this.referenceCode = requireReferenceCode(referenceCode);
        this.txType = Objects.requireNonNull(txType, "txType must not be null");
        this.currency = normalizeCurrency(currency);
        this.description = normalizeDescription(description);
        this.originalJournalId = originalJournalId;
        this.createdBy = createdBy;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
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

    public UUID getId() {
        return id;
    }

    public String getReferenceCode() {
        return referenceCode;
    }

    public JournalTxType getTxType() {
        return txType;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public UUID getOriginalJournalId() {
        return originalJournalId;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    private static String requireReferenceCode(String referenceCode) {
        if (referenceCode == null || referenceCode.isBlank()) {
            throw new IllegalArgumentException("referenceCode must not be blank");
        }
        String trimmed = referenceCode.trim();
        if (trimmed.length() > MAX_REFERENCE_CODE_LENGTH) {
            throw new IllegalArgumentException(
                    "referenceCode must not exceed " + MAX_REFERENCE_CODE_LENGTH + " characters");
        }
        return trimmed;
    }

    private static String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException(
                    "description must not exceed " + MAX_DESCRIPTION_LENGTH + " characters");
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
        JournalTransaction other = (JournalTransaction) o;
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
        return "JournalTransaction{id=" + id
                + ", referenceCode='" + referenceCode + '\''
                + ", txType=" + txType
                + ", currency='" + currency + '\''
                + ", originalJournalId=" + originalJournalId
                + ", createdAt=" + createdAt
                + '}';
    }
}

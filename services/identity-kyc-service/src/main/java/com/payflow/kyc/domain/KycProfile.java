package com.payflow.kyc.domain;

import com.payflow.common.persistence.BaseEntity;
import com.payflow.identity.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.proxy.HibernateProxy;

/**
 * User KYC compliance profile mapped to {@code kyc_profiles}.
 *
 * <p>By compliance design, only {@code document_type} and {@code document_last4} are persisted;
 * full raw identification numbers are never stored or included in {@link #toString()}.</p>
 */
@Entity
@Table(
        name = "kyc_profiles",
        uniqueConstraints = @UniqueConstraint(name = "uk_kyc_profiles_user_id", columnNames = "user_id")
)
public class KycProfile extends BaseEntity {

    public static final int DOCUMENT_LAST4_LENGTH = 4;
    public static final int MAX_REJECTION_REASON_LENGTH = 500;
    /** Shared separator rule reused by {@code ValidDocumentNumberValidator} so validation and extraction cannot drift. */
    public static final Pattern SEPARATOR_PATTERN = Pattern.compile("[ -]+");
    private static final Pattern LAST4_PATTERN = Pattern.compile("^[A-Z0-9]{4}$");
    private static final Pattern ALPHANUMERIC_PATTERN = Pattern.compile("^[A-Za-z0-9]+$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "tier", nullable = false, length = 16)
    private KycTier tier;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private KycStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", nullable = false, length = 32)
    private KycDocumentType documentType;

    @Column(name = "document_last4", nullable = false, length = 4)
    private String documentLast4;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by")
    private User verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    protected KycProfile() {
        // Required by JPA
    }

    /**
     * Creates a new pending KYC profile defaulting to {@link KycTier#TIER_0}.
     */
    public KycProfile(User user, KycDocumentType documentType, String documentLast4) {
        this.user = Objects.requireNonNull(user, "user must not be null");
        this.tier = KycTier.TIER_0;
        this.status = KycStatus.PENDING;
        this.documentType = Objects.requireNonNull(documentType, "documentType must not be null");
        this.documentLast4 = normalizeLast4(documentLast4);
    }

    /**
     * Extracts and uppercases only the last 4 alphanumeric characters from a raw document number.
     * Spaces and hyphens are ignored; raw document numbers are never stored or echoed in error messages.
     */
    public static String extractDocumentLast4(String rawDocumentNumber) {
        if (rawDocumentNumber == null || rawDocumentNumber.isBlank()) {
            throw new IllegalArgumentException("documentNumber must not be blank");
        }
        String compact = SEPARATOR_PATTERN.matcher(rawDocumentNumber).replaceAll("");
        if (compact.length() < DOCUMENT_LAST4_LENGTH || !ALPHANUMERIC_PATTERN.matcher(compact).matches()) {
            throw new IllegalArgumentException("documentNumber must contain at least 4 alphanumeric characters");
        }
        return compact.substring(compact.length() - DOCUMENT_LAST4_LENGTH).toUpperCase(Locale.ROOT);
    }

    /**
     * Resubmits a previously rejected KYC profile back to {@link KycStatus#PENDING}.
     */
    public void resubmit(KycDocumentType documentType, String documentLast4) {
        if (this.status != KycStatus.REJECTED) {
            throw new IllegalStateException("Only REJECTED KYC profiles can be resubmitted");
        }
        KycDocumentType validatedType = Objects.requireNonNull(documentType, "documentType must not be null");
        String validatedLast4 = normalizeLast4(documentLast4);
        this.documentType = validatedType;
        this.documentLast4 = validatedLast4;
        this.status = KycStatus.PENDING;
        this.verifiedBy = null;
        this.verifiedAt = null;
        this.rejectionReason = null;
    }

    /**
     * Approves a pending KYC profile, upgrading its tier to {@link KycTier#TIER_1} or
     * {@link KycTier#TIER_2} and recording verifier identity and timestamp.
     */
    public void approve(KycTier targetTier, User verifier, Instant verifiedAt) {
        if (this.status != KycStatus.PENDING) {
            throw new IllegalStateException("Only PENDING KYC profiles can be approved");
        }
        Objects.requireNonNull(targetTier, "targetTier must not be null");
        if (targetTier == KycTier.TIER_0) {
            throw new IllegalArgumentException("Approval tier must be TIER_1 or TIER_2");
        }
        User validatedVerifier = Objects.requireNonNull(verifier, "verifier must not be null");
        Instant validatedVerifiedAt = Objects.requireNonNull(verifiedAt, "verifiedAt must not be null");
        this.tier = targetTier;
        this.status = KycStatus.APPROVED;
        this.verifiedBy = validatedVerifier;
        this.verifiedAt = validatedVerifiedAt;
        this.rejectionReason = null;
    }

    /**
     * Rejects a pending KYC profile with a mandatory non-blank reason and records verifier
     * identity and timestamp without upgrading tier.
     */
    public void reject(String rejectionReason, User verifier, Instant verifiedAt) {
        if (this.status != KycStatus.PENDING) {
            throw new IllegalStateException("Only PENDING KYC profiles can be rejected");
        }
        if (rejectionReason == null || rejectionReason.isBlank()) {
            throw new IllegalArgumentException("rejectionReason must not be blank");
        }
        String trimmedReason = rejectionReason.trim();
        if (trimmedReason.length() > MAX_REJECTION_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    "rejectionReason must not exceed " + MAX_REJECTION_REASON_LENGTH + " characters");
        }
        User validatedVerifier = Objects.requireNonNull(verifier, "verifier must not be null");
        Instant validatedVerifiedAt = Objects.requireNonNull(verifiedAt, "verifiedAt must not be null");
        this.status = KycStatus.REJECTED;
        this.verifiedBy = validatedVerifier;
        this.verifiedAt = validatedVerifiedAt;
        this.rejectionReason = trimmedReason;
    }

    public UUID getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public KycTier getTier() {
        return tier;
    }

    public KycStatus getStatus() {
        return status;
    }

    public KycDocumentType getDocumentType() {
        return documentType;
    }

    public String getDocumentLast4() {
        return documentLast4;
    }

    public User getVerifiedBy() {
        return verifiedBy;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    private static String normalizeLast4(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("documentLast4 must not be blank");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!LAST4_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("documentLast4 must be exactly 4 alphanumeric characters");
        }
        return normalized;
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
        KycProfile other = (KycProfile) o;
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
        return "KycProfile{id=" + id
                + ", tier=" + tier
                + ", status=" + status
                + ", documentType=" + documentType
                + '}';
    }
}

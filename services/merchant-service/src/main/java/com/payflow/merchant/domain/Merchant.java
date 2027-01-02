package com.payflow.merchant.domain;

import com.payflow.common.persistence.BaseEntity;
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
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.proxy.HibernateProxy;

@Entity
@Table(
        name = "merchants",
        uniqueConstraints = @UniqueConstraint(name = "uk_merchants_owner_user_id", columnNames = "owner_user_id")
)
public class Merchant extends BaseEntity {

    public static final int MAX_BUSINESS_NAME_LENGTH = 150;
    public static final int MAX_BUSINESS_CATEGORY_LENGTH = 80;
    public static final int MAX_FEE_BPS = 10_000;
    private static final Pattern ISO_CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    @Column(name = "business_name", nullable = false, length = MAX_BUSINESS_NAME_LENGTH)
    private String businessName;

    @Column(name = "business_category", nullable = false, length = MAX_BUSINESS_CATEGORY_LENGTH)
    private String businessCategory;

    @Column(name = "fee_bps", nullable = false)
    private int feeBps;

    @Column(name = "default_currency", nullable = false, length = 3, updatable = false)
    private String defaultCurrency;

    @Column(name = "wallet_account_id")
    private UUID walletAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private MerchantStatus status;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Merchant() {
        // Required by JPA
    }

    public Merchant(
            UUID ownerUserId,
            String businessName,
            String businessCategory,
            int feeBps,
            String defaultCurrency
    ) {
        this.ownerUserId = Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        this.businessName = requireBounded(businessName, "businessName", MAX_BUSINESS_NAME_LENGTH);
        this.businessCategory = requireBounded(businessCategory, "businessCategory", MAX_BUSINESS_CATEGORY_LENGTH);
        if (feeBps < 0 || feeBps > MAX_FEE_BPS) {
            throw new IllegalArgumentException("feeBps must be between 0 and " + MAX_FEE_BPS);
        }
        this.feeBps = feeBps;
        this.defaultCurrency = normalizeCurrency(defaultCurrency);
        this.status = MerchantStatus.ACTIVE;
    }

    public void attachWalletAccount(UUID walletAccountId) {
        this.walletAccountId = Objects.requireNonNull(walletAccountId, "walletAccountId must not be null");
    }

    public void markPending() {
        this.status = MerchantStatus.PENDING;
    }

    public void suspend() {
        this.status = MerchantStatus.SUSPENDED;
    }

    public void activate() {
        this.status = MerchantStatus.ACTIVE;
    }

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

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public String getBusinessName() {
        return businessName;
    }

    public String getBusinessCategory() {
        return businessCategory;
    }

    public int getFeeBps() {
        return feeBps;
    }

    public String getDefaultCurrency() {
        return defaultCurrency;
    }

    public UUID getWalletAccountId() {
        return walletAccountId;
    }

    public MerchantStatus getStatus() {
        return status;
    }

    public Long getVersion() {
        return version;
    }

    private static String requireBounded(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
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
        Class<?> oClass = o instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass() : o.getClass();
        Class<?> tClass = this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass() : this.getClass();
        if (tClass != oClass) {
            return false;
        }
        Merchant other = (Merchant) o;
        return getId() != null && Objects.equals(getId(), other.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass().hashCode() : getClass().hashCode();
    }

    @Override
    public String toString() {
        return "Merchant{id=" + id + ", ownerUserId=" + ownerUserId + ", status=" + status + '}';
    }
}

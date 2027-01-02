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
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.proxy.HibernateProxy;

/**
 * Hashed server-to-server API key mapped to {@code merchant_api_keys}.
 * Never stores plaintext secrets; {@code keyHash} is excluded from {@link #toString()}.
 */
@Entity
@Table(
        name = "merchant_api_keys",
        uniqueConstraints = @UniqueConstraint(name = "uk_merchant_api_keys_key_hash", columnNames = "key_hash")
)
public class MerchantApiKey extends BaseEntity {

    public static final int MAX_PREFIX_LENGTH = 24;
    public static final int MAX_LABEL_LENGTH = 120;
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private UUID merchantId;

    @Column(name = "key_prefix", nullable = false, length = MAX_PREFIX_LENGTH, updatable = false)
    private String keyPrefix;

    @Column(name = "key_hash", nullable = false, length = 64, updatable = false)
    private String keyHash;

    @Column(name = "label", nullable = false, length = MAX_LABEL_LENGTH)
    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private ApiKeyStatus status;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    protected MerchantApiKey() {
        // Required by JPA
    }

    public MerchantApiKey(UUID merchantId, String keyPrefix, String keyHash, String label, Instant expiresAt) {
        this.merchantId = Objects.requireNonNull(merchantId, "merchantId must not be null");
        if (keyPrefix == null || keyPrefix.isBlank() || keyPrefix.trim().length() > MAX_PREFIX_LENGTH) {
            throw new IllegalArgumentException("keyPrefix must be non-blank and at most " + MAX_PREFIX_LENGTH + " chars");
        }
        if (keyHash == null || !SHA256_HEX.matcher(keyHash).matches()) {
            throw new IllegalArgumentException("keyHash must be a 64-character lowercase SHA-256 hex digest");
        }
        if (label == null || label.isBlank() || label.trim().length() > MAX_LABEL_LENGTH) {
            throw new IllegalArgumentException("label must be non-blank and at most " + MAX_LABEL_LENGTH + " chars");
        }
        this.keyPrefix = keyPrefix.trim();
        this.keyHash = keyHash;
        this.label = label.trim();
        this.status = ApiKeyStatus.ACTIVE;
        this.expiresAt = expiresAt;
    }

    public boolean isUsable(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return this.status == ApiKeyStatus.ACTIVE
                && (this.expiresAt == null || this.expiresAt.isAfter(now));
    }

    public void markUsed(Instant now) {
        this.lastUsedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void revoke() {
        this.status = ApiKeyStatus.REVOKED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getMerchantId() {
        return merchantId;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public String getKeyHash() {
        return keyHash;
    }

    public String getLabel() {
        return label;
    }

    public ApiKeyStatus getStatus() {
        return status;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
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
        MerchantApiKey other = (MerchantApiKey) o;
        return getId() != null && Objects.equals(getId(), other.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass().hashCode() : getClass().hashCode();
    }

    @Override
    public String toString() {
        return "MerchantApiKey{id=" + id + ", merchantId=" + merchantId + ", keyPrefix='" + keyPrefix
                + "', status=" + status + '}';
    }
}

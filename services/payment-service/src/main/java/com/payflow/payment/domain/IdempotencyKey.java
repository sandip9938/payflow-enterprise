package com.payflow.payment.domain;

import com.payflow.common.exception.InvalidStateTransitionException;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.type.SqlTypes;

/**
 * API idempotency record mapped to {@code idempotency_keys}.
 * Prevents duplicate execution of money-moving requests scoped by {@code (actor_id, idempotency_key)}.
 */
@Entity
@Table(
        name = "idempotency_keys",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_idempotency_actor_key",
                columnNames = {"actor_id", "idempotency_key"}
        )
)
public class IdempotencyKey extends BaseEntity {

    public static final int MAX_KEY_LENGTH = 128;
    public static final int MAX_ENDPOINT_LENGTH = 120;
    public static final int HASH_LENGTH = 64;
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "actor_id", nullable = false, updatable = false)
    private UUID actorId;

    @Column(name = "idempotency_key", nullable = false, length = MAX_KEY_LENGTH, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = HASH_LENGTH, updatable = false)
    private String requestHash;

    @Column(name = "endpoint", nullable = false, length = MAX_ENDPOINT_LENGTH, updatable = false)
    private String endpoint;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private IdempotencyStatus status;

    @Column(name = "response_status")
    private Integer responseStatus;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_body", columnDefinition = "jsonb")
    private String responseBody;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    protected IdempotencyKey() {
        // Required by JPA
    }

    public IdempotencyKey(
            UUID actorId,
            String idempotencyKey,
            String requestHash,
            String endpoint,
            Instant expiresAt
    ) {
        this.actorId = Objects.requireNonNull(actorId, "actorId must not be null");
        this.idempotencyKey = requireNonBlank(idempotencyKey, "idempotencyKey", MAX_KEY_LENGTH);
        this.requestHash = requireSha256Hex(requestHash);
        this.endpoint = requireNonBlank(endpoint, "endpoint", MAX_ENDPOINT_LENGTH);
        this.status = IdempotencyStatus.IN_PROGRESS;
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    /**
     * Marks an in-progress idempotency record as {@code COMPLETED} with its replayable response.
     */
    public void markCompleted(int responseStatus, String responseBody) {
        requireInProgress(IdempotencyStatus.COMPLETED);
        validateHttpStatus(responseStatus);
        this.status = IdempotencyStatus.COMPLETED;
        this.responseStatus = responseStatus;
        this.responseBody = responseBody;
    }

    /**
     * Marks an in-progress idempotency record as {@code FAILED}.
     */
    public void markFailed(Integer responseStatus, String responseBody) {
        requireInProgress(IdempotencyStatus.FAILED);
        if (responseStatus != null) {
            validateHttpStatus(responseStatus);
        }
        this.status = IdempotencyStatus.FAILED;
        this.responseStatus = responseStatus;
        this.responseBody = responseBody;
    }

    /**
     * Compares the stored SHA-256 request hash against {@code candidateHash} in constant time.
     */
    public boolean matchesRequestHash(String candidateHash) {
        if (candidateHash == null || !SHA256_HEX_PATTERN.matcher(candidateHash).matches()) {
            return false;
        }
        return MessageDigest.isEqual(
                this.requestHash.getBytes(StandardCharsets.US_ASCII),
                candidateHash.getBytes(StandardCharsets.US_ASCII)
        );
    }

    public boolean isExpired(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return !this.expiresAt.isAfter(now);
    }

    public UUID getId() {
        return id;
    }

    public UUID getActorId() {
        return actorId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public IdempotencyStatus getStatus() {
        return status;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    private void requireInProgress(IdempotencyStatus target) {
        if (this.status != IdempotencyStatus.IN_PROGRESS) {
            throw new InvalidStateTransitionException(
                    "IDEMPOTENCY_ALREADY_FINALIZED",
                    "Idempotency Key Already Finalized",
                    "Cannot transition idempotency key from " + this.status + " to " + target + "."
            );
        }
    }

    private static void validateHttpStatus(int responseStatus) {
        if (responseStatus < 100 || responseStatus > 599) {
            throw new IllegalArgumentException("responseStatus must be a valid HTTP status code (100-599)");
        }
    }

    private static String requireNonBlank(String value, String fieldName, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + " must not exceed " + maxLength + " characters");
        }
        return trimmed;
    }

    private static String requireSha256Hex(String requestHash) {
        if (requestHash == null || !SHA256_HEX_PATTERN.matcher(requestHash).matches()) {
            throw new IllegalArgumentException("requestHash must be a 64-character lowercase SHA-256 hex string");
        }
        return requestHash;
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
        IdempotencyKey other = (IdempotencyKey) o;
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
        return "IdempotencyKey{id=" + id
                + ", actorId=" + actorId
                + ", endpoint='" + endpoint + '\''
                + ", status=" + status
                + ", responseStatus=" + responseStatus
                + ", expiresAt=" + expiresAt
                + '}';
    }
}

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
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "webhook_endpoints")
public class WebhookEndpoint extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private UUID merchantId;

    @Column(name = "url", nullable = false, length = 512)
    private String url;

    @Column(name = "signing_secret", nullable = false, length = 128)
    private String signingSecret;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "subscribed_events", nullable = false, columnDefinition = "jsonb")
    private String subscribedEvents;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private WebhookEndpointStatus status;

    protected WebhookEndpoint() {
        // Required by JPA
    }

    public WebhookEndpoint(UUID merchantId, String url, String signingSecret, String subscribedEvents) {
        this.merchantId = Objects.requireNonNull(merchantId, "merchantId must not be null");
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        if (signingSecret == null || signingSecret.isBlank()) {
            throw new IllegalArgumentException("signingSecret must not be blank");
        }
        if (subscribedEvents == null || subscribedEvents.isBlank()) {
            throw new IllegalArgumentException("subscribedEvents must not be blank");
        }
        this.url = url.trim();
        this.signingSecret = signingSecret;
        this.subscribedEvents = subscribedEvents;
        this.status = WebhookEndpointStatus.ACTIVE;
    }

    public UUID getId() {
        return id;
    }

    public UUID getMerchantId() {
        return merchantId;
    }

    public String getUrl() {
        return url;
    }

    public String getSigningSecret() {
        return signingSecret;
    }

    public String getSubscribedEvents() {
        return subscribedEvents;
    }

    public WebhookEndpointStatus getStatus() {
        return status;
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
        WebhookEndpoint other = (WebhookEndpoint) o;
        return getId() != null && Objects.equals(getId(), other.getId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy p ? p.getHibernateLazyInitializer().getPersistentClass().hashCode() : getClass().hashCode();
    }

    @Override
    public String toString() {
        return "WebhookEndpoint{id=" + id + ", merchantId=" + merchantId + ", status=" + status + '}';
    }
}

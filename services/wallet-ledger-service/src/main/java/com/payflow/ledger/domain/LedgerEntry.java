package com.payflow.ledger.domain;

import com.payflow.common.util.MoneyUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.proxy.HibernateProxy;

/**
 * Append-only immutable double-entry posting leg mapped to {@code ledger_entries}.
 * Stores the exact {@code balance_after} snapshot of the target account immediately after this leg.
 */
@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "journal_id", nullable = false, updatable = false)
    private UUID journalId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, length = 16, updatable = false)
    private LedgerDirection direction;

    @Column(name = "amount", nullable = false, precision = MoneyUtils.MAX_PRECISION, scale = MoneyUtils.SCALE, updatable = false)
    private BigDecimal amount;

    @Column(name = "balance_after", nullable = false, precision = MoneyUtils.MAX_PRECISION, scale = MoneyUtils.SCALE, updatable = false)
    private BigDecimal balanceAfter;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
        // Required by JPA
    }

    public LedgerEntry(
            UUID journalId,
            UUID accountId,
            LedgerDirection direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            Instant createdAt
    ) {
        this.journalId = Objects.requireNonNull(journalId, "journalId must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.direction = Objects.requireNonNull(direction, "direction must not be null");
        this.amount = MoneyUtils.requirePositive(amount, "amount");
        this.balanceAfter = MoneyUtils.normalize(balanceAfter, "balanceAfter");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public UUID getId() {
        return id;
    }

    public UUID getJournalId() {
        return journalId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public LedgerDirection getDirection() {
        return direction;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getBalanceAfter() {
        return balanceAfter;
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
        Class<?> oEffectiveClass = o instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass()
                : o.getClass();
        Class<?> thisEffectiveClass = this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass()
                : this.getClass();
        if (thisEffectiveClass != oEffectiveClass) {
            return false;
        }
        LedgerEntry other = (LedgerEntry) o;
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
        return "LedgerEntry{id=" + id
                + ", journalId=" + journalId
                + ", accountId=" + accountId
                + ", direction=" + direction
                + ", amount=" + amount
                + ", balanceAfter=" + balanceAfter
                + ", createdAt=" + createdAt
                + '}';
    }
}

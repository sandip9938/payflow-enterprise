package com.payflow.account.domain;

import com.payflow.common.exception.BusinessRuleException;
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
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.proxy.HibernateProxy;

/**
 * Wallet or platform system account entity mapped to {@code accounts}.
 * Cached {@code balance} uses exact {@code NUMERIC(19, 4)} arithmetic and is protected
 * by both optimistic locking ({@link Version}) and future pessimistic locking in ledger flows.
 */
@Entity
@Table(
        name = "accounts",
        uniqueConstraints = @UniqueConstraint(name = "uk_accounts_account_number", columnNames = "account_number")
)
public class Account extends BaseEntity {

    public static final int MAX_ACCOUNT_NUMBER_LENGTH = 32;
    private static final Pattern ISO_CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");
    private static final BigDecimal ZERO_BALANCE = MoneyUtils.normalize(BigDecimal.ZERO);

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_number", nullable = false, length = MAX_ACCOUNT_NUMBER_LENGTH, updatable = false)
    private String accountNumber;

    @Column(name = "owner_user_id", updatable = false)
    private UUID ownerUserId;

    @Column(name = "merchant_id", updatable = false)
    private UUID merchantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 32, updatable = false)
    private AccountType accountType;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "balance", nullable = false, precision = MoneyUtils.MAX_PRECISION, scale = MoneyUtils.SCALE)
    private BigDecimal balance;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private AccountStatus status;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Account() {
        // Required by JPA
    }

    public Account(
            String accountNumber,
            UUID ownerUserId,
            UUID merchantId,
            AccountType accountType,
            String currency,
            BigDecimal balance,
            AccountStatus status
    ) {
        String normalizedNumber = requireAccountNumber(accountNumber);
        AccountType requiredType = Objects.requireNonNull(accountType, "accountType must not be null");
        String normalizedCurrency = normalizeCurrency(currency);
        BigDecimal normalizedBalance = MoneyUtils.normalize(balance, "balance");
        AccountStatus requiredStatus = Objects.requireNonNull(status, "status must not be null");

        validateOwnerShape(requiredType, ownerUserId, merchantId);
        if (!requiredType.isSystemAccount() && normalizedBalance.signum() < 0) {
            throw new IllegalArgumentException("Non-system account balance must not be negative");
        }

        this.accountNumber = normalizedNumber;
        this.ownerUserId = ownerUserId;
        this.merchantId = merchantId;
        this.accountType = requiredType;
        this.currency = normalizedCurrency;
        this.balance = normalizedBalance;
        this.status = requiredStatus;
    }

    /**
     * Creates a new active personal wallet account with a {@code 0.0000} balance.
     */
    public static Account createPersonal(String accountNumber, UUID ownerUserId, String currency) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        return new Account(
                accountNumber,
                ownerUserId,
                null,
                AccountType.PERSONAL,
                currency,
                ZERO_BALANCE,
                AccountStatus.ACTIVE
        );
    }

    /**
     * Creates a new active merchant wallet account with a {@code 0.0000} balance.
     */
    public static Account createMerchant(String accountNumber, UUID merchantId, UUID ownerUserId, String currency) {
        Objects.requireNonNull(merchantId, "merchantId must not be null");
        return new Account(
                accountNumber,
                ownerUserId,
                merchantId,
                AccountType.MERCHANT,
                currency,
                ZERO_BALANCE,
                AccountStatus.ACTIVE
        );
    }

    /**
     * Validates and normalizes a 3-letter ISO-4217 currency code to uppercase.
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

    public String getAccountNumber() {
        return accountNumber;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public UUID getMerchantId() {
        return merchantId;
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public Long getVersion() {
        return version;
    }

    public boolean isSystemAccount() {
        return accountType.isSystemAccount();
    }

    /**
     * Transitions the account status while enforcing lifecycle invariants:
     * same-status transitions and any transition out of {@link AccountStatus#CLOSED} are rejected
     * with {@link InvalidStateTransitionException}, and closing a non-system account with a
     * non-zero balance is rejected with {@link BusinessRuleException} ({@code ACCOUNT_NON_ZERO_BALANCE}).
     * {@link AccountStatus#FROZEN} remains allowed for accounts with non-zero balances.
     */
    public void updateStatus(AccountStatus newStatus) {
        AccountStatus target = Objects.requireNonNull(newStatus, "newStatus must not be null");
        if (this.status == target) {
            throw new InvalidStateTransitionException(
                    "INVALID_ACCOUNT_STATUS_TRANSITION",
                    "Invalid Account Status Transition",
                    "Account is already in status " + target + "."
            );
        }
        if (this.status == AccountStatus.CLOSED) {
            throw new InvalidStateTransitionException(
                    "ACCOUNT_CLOSED",
                    "Account Already Closed",
                    "Cannot transition account from CLOSED to " + target + "."
            );
        }
        if (target == AccountStatus.CLOSED && !isSystemAccount() && this.balance.signum() > 0) {
            throw new BusinessRuleException(
                    "ACCOUNT_NON_ZERO_BALANCE",
                    "Account Has Non-Zero Balance",
                    "Cannot close an account with a non-zero balance. Freeze the account or withdraw funds first."
            );
        }
        this.status = target;
    }

    /**
     * Applies a {@code CREDIT} posting under the liability wallet model (increases balance).
     * Rejects non-active accounts and amounts violating {@code NUMERIC(19, 4)} positivity/precision.
     *
     * @return the updated account balance snapshot ({@code balance_after})
     */
    public BigDecimal credit(BigDecimal amount) {
        requireActiveStatus();
        BigDecimal normalizedAmount = MoneyUtils.requirePositive(amount, "amount");
        BigDecimal updated = normalizeBalanceAfterMath(this.balance.add(normalizedAmount));
        this.balance = updated;
        return updated;
    }

    /**
     * Applies a {@code DEBIT} posting under the liability wallet model (decreases balance).
     * Rejects non-active accounts and prevents non-system wallets from going negative.
     *
     * @return the updated account balance snapshot ({@code balance_after})
     */
    public BigDecimal debit(BigDecimal amount) {
        requireActiveStatus();
        BigDecimal normalizedAmount = MoneyUtils.requirePositive(amount, "amount");
        BigDecimal updated = this.balance.subtract(normalizedAmount);
        if (!isSystemAccount() && updated.signum() < 0) {
            throw new BusinessRuleException(
                    "INSUFFICIENT_FUNDS",
                    "Insufficient Funds",
                    "Account balance is insufficient for the requested debit."
            );
        }
        BigDecimal normalizedUpdated = normalizeBalanceAfterMath(updated);
        this.balance = normalizedUpdated;
        return normalizedUpdated;
    }

    private void requireActiveStatus() {
        if (this.status != AccountStatus.ACTIVE) {
            throw new BusinessRuleException(
                    "ACCOUNT_NOT_ACTIVE",
                    "Account Not Active",
                    "Account status must be ACTIVE to post ledger entries (current status: " + this.status + ")."
            );
        }
    }

    private static BigDecimal normalizeBalanceAfterMath(BigDecimal candidate) {
        try {
            return MoneyUtils.normalize(candidate, "balance");
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException(
                    "BALANCE_OVERFLOW",
                    "Balance Precision Overflow",
                    "Resulting account balance exceeds supported NUMERIC(19, 4) precision."
            );
        }
    }

    private static String requireAccountNumber(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new IllegalArgumentException("accountNumber must not be blank");
        }
        String trimmed = accountNumber.trim();
        if (trimmed.length() > MAX_ACCOUNT_NUMBER_LENGTH) {
            throw new IllegalArgumentException(
                    "accountNumber must not exceed " + MAX_ACCOUNT_NUMBER_LENGTH + " characters");
        }
        return trimmed;
    }

    private static void validateOwnerShape(AccountType type, UUID ownerUserId, UUID merchantId) {
        switch (type) {
            case PERSONAL -> {
                if (ownerUserId == null || merchantId != null) {
                    throw new IllegalArgumentException(
                            "PERSONAL account requires ownerUserId and must not have merchantId");
                }
            }
            case MERCHANT -> {
                if (merchantId == null) {
                    throw new IllegalArgumentException("MERCHANT account requires merchantId");
                }
            }
            case SYSTEM_CLEARING, SYSTEM_FEE_REVENUE, SYSTEM_SETTLEMENT -> {
                if (ownerUserId != null || merchantId != null) {
                    throw new IllegalArgumentException(
                            "System account must not have ownerUserId or merchantId");
                }
            }
        }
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
        Account other = (Account) o;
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
        return "Account{id=" + id
                + ", accountNumber='" + accountNumber + '\''
                + ", accountType=" + accountType
                + ", currency='" + currency + '\''
                + ", status=" + status
                + ", version=" + version
                + '}';
    }
}

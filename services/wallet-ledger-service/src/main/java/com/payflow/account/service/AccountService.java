package com.payflow.account.service;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.repository.AccountRepository;
import com.payflow.account.security.RoleName;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.PagedResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Provisions personal and merchant wallets idempotently and resolves seeded platform system accounts.
 *
 * <p>Each insert executes inside an explicit {@link TransactionDefinition#PROPAGATION_REQUIRES_NEW}
 * transaction backed by {@link PlatformTransactionManager} so a concurrent unique-constraint
 * violation rolls back only the inner write attempt and never poisons an outer transaction.
 * Post-race recovery lookups run in a clean {@code REQUIRES_NEW} read-only transaction.</p>
 */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final String PERSONAL_UNIQUE_INDEX = "ux_accounts_personal_owner_currency";
    private static final String MERCHANT_UNIQUE_INDEX = "ux_accounts_merchant_currency";
    private static final String ACCOUNT_NUMBER_UNIQUE_CONSTRAINT = "uk_accounts_account_number";

    private final AccountRepository accountRepository;
    private final AccountNumberGenerator accountNumberGenerator;
    private final AccountProvisioningProperties provisioningProperties;
    private final AccountAuditClient auditClient;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate requiresNewWriteTemplate;
    private final TransactionTemplate requiresNewReadTemplate;

    public AccountService(
            AccountRepository accountRepository,
            AccountNumberGenerator accountNumberGenerator,
            AccountProvisioningProperties provisioningProperties,
            AccountAuditClient auditClient,
            PlatformTransactionManager transactionManager
    ) {
        this.accountRepository = Objects.requireNonNull(accountRepository, "accountRepository must not be null");
        this.accountNumberGenerator = Objects.requireNonNull(
                accountNumberGenerator, "accountNumberGenerator must not be null");
        this.provisioningProperties = Objects.requireNonNull(
                provisioningProperties, "provisioningProperties must not be null");
        this.auditClient = Objects.requireNonNull(auditClient, "auditClient must not be null");
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");

        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewWriteTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewWriteTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.requiresNewReadTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewReadTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewReadTemplate.setReadOnly(true);
    }

    /**
     * Idempotently provisions an active personal wallet in the configured default currency.
     */
    public AccountProvisioningResult provisionPersonalWallet(UUID ownerUserId) {
        return provisionPersonalWallet(ownerUserId, provisioningProperties.defaultCurrency());
    }

    /**
     * Idempotently provisions an active personal wallet with {@code 0.0000} balance for
     * {@code (ownerUserId, currency)}. Concurrent duplicate calls safely return the winning wallet.
     */
    public AccountProvisioningResult provisionPersonalWallet(UUID ownerUserId, String currency) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        String normalizedCurrency = normalizeOrDefaultCurrency(currency);

        Optional<Account> existing = accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(
                ownerUserId, AccountType.PERSONAL, normalizedCurrency);
        if (existing.isPresent()) {
            return new AccountProvisioningResult(existing.get(), false);
        }

        String accountNumber = accountNumberGenerator.forPersonalWallet(ownerUserId, normalizedCurrency);
        try {
            Account saved = Objects.requireNonNull(requiresNewWriteTemplate.execute(status -> {
                Account wallet = Account.createPersonal(accountNumber, ownerUserId, normalizedCurrency);
                return accountRepository.saveAndFlush(wallet);
            }));
            log.info("Provisioned personal wallet [accountId={}, accountNumber={}, ownerUserId={}, currency={}]",
                    saved.getId(), saved.getAccountNumber(), ownerUserId, normalizedCurrency);
            return new AccountProvisioningResult(saved, true);
        } catch (DataIntegrityViolationException ex) {
            if (!isUniqueViolation(ex, PERSONAL_UNIQUE_INDEX, ACCOUNT_NUMBER_UNIQUE_CONSTRAINT)) {
                throw ex;
            }
            Account winner = Objects.requireNonNull(requiresNewReadTemplate.execute(status ->
                            accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(
                                    ownerUserId, AccountType.PERSONAL, normalizedCurrency)))
                    .orElseThrow(() -> ex);
            log.debug("Personal wallet already provisioned concurrently [accountId={}, ownerUserId={}, currency={}]",
                    winner.getId(), ownerUserId, normalizedCurrency);
            return new AccountProvisioningResult(winner, false);
        }
    }

    /**
     * Idempotently provisions an active merchant wallet with {@code 0.0000} balance for
     * {@code (merchantId, currency)}. Concurrent duplicate calls safely return the winning wallet.
     */
    public AccountProvisioningResult provisionMerchantWallet(UUID merchantId, UUID ownerUserId, String currency) {
        Objects.requireNonNull(merchantId, "merchantId must not be null");
        String normalizedCurrency = normalizeOrDefaultCurrency(currency);

        Optional<Account> existing = accountRepository.findByMerchantIdAndAccountTypeAndCurrency(
                merchantId, AccountType.MERCHANT, normalizedCurrency);
        if (existing.isPresent()) {
            return new AccountProvisioningResult(existing.get(), false);
        }

        String accountNumber = accountNumberGenerator.forMerchantWallet(merchantId, normalizedCurrency);
        try {
            Account saved = Objects.requireNonNull(requiresNewWriteTemplate.execute(status -> {
                Account wallet = Account.createMerchant(accountNumber, merchantId, ownerUserId, normalizedCurrency);
                return accountRepository.saveAndFlush(wallet);
            }));
            log.info("Provisioned merchant wallet [accountId={}, accountNumber={}, merchantId={}, currency={}]",
                    saved.getId(), saved.getAccountNumber(), merchantId, normalizedCurrency);
            return new AccountProvisioningResult(saved, true);
        } catch (DataIntegrityViolationException ex) {
            if (!isUniqueViolation(ex, MERCHANT_UNIQUE_INDEX, ACCOUNT_NUMBER_UNIQUE_CONSTRAINT)) {
                throw ex;
            }
            Account winner = Objects.requireNonNull(requiresNewReadTemplate.execute(status ->
                            accountRepository.findByMerchantIdAndAccountTypeAndCurrency(
                                    merchantId, AccountType.MERCHANT, normalizedCurrency)))
                    .orElseThrow(() -> ex);
            log.debug("Merchant wallet already provisioned concurrently [accountId={}, merchantId={}, currency={}]",
                    winner.getId(), merchantId, normalizedCurrency);
            return new AccountProvisioningResult(winner, false);
        }
    }

    /**
     * Lists all wallet accounts owned by the specified user, ordered deterministically by
     * {@code created_at ASC, id ASC}.
     */
    @Transactional(readOnly = true)
    public List<Account> listAccountsForUser(UUID callerUserId) {
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        return accountRepository.findAllByOwnerUserIdOrderByCreatedAtAscIdAsc(callerUserId);
    }

    /**
     * Searches wallet and system accounts for Admin/Auditor inspection.
     * Accepts a partial account number substring or an exact account/owner UUID.
     */
    @Transactional(readOnly = true)
    public PagedResponse<Account> listAccountsForAdmin(
            String query,
            AccountStatus status,
            AccountType accountType,
            int page,
            int size
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        String trimmed = (query == null || query.isBlank()) ? null : query.trim();
        UUID queryUuid = null;
        String searchPattern = null;
        if (trimmed != null) {
            try {
                queryUuid = UUID.fromString(trimmed);
            } catch (IllegalArgumentException ignored) {
                String escaped = trimmed.toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\")
                        .replace("%", "\\%")
                        .replace("_", "\\_");
                searchPattern = "%" + escaped + "%";
            }
        }
        Page<Account> result = accountRepository.searchAccounts(
                status, accountType, searchPattern, queryUuid, PageRequest.of(safePage, safeSize));
        return PagedResponse.from(result);
    }

    /**
     * Returns account details after enforcing ownership authorization:
     * {@code ROLE_ADMIN} and {@code ROLE_AUDITOR} may inspect any account, while other callers
     * may only inspect accounts where {@code ownerUserId} matches {@code callerUserId}.
     */
    @Transactional(readOnly = true)
    public Account getAccountForCaller(UUID accountId, UUID callerUserId, Set<RoleName> callerRoles) {
        Objects.requireNonNull(accountId, "accountId must not be null");
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");

        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "ACCOUNT_NOT_FOUND",
                        "Account " + accountId + " was not found."
                ));

        boolean privilegedReader = callerRoles.contains(RoleName.ROLE_ADMIN)
                || callerRoles.contains(RoleName.ROLE_AUDITOR);
        if (!privilegedReader && !callerUserId.equals(account.getOwnerUserId())) {
            log.warn("Denied cross-account read [accountId={}, callerUserId={}]", accountId, callerUserId);
            throw new ForbiddenOperationException(
                    "ACCOUNT_ACCESS_DENIED",
                    "You do not have permission to access this account."
            );
        }
        return account;
    }

    /**
     * Updates the lifecycle status ({@code ACTIVE}, {@code FROZEN}, or {@code CLOSED}) of a
     * non-system wallet account under a pessimistic row lock so concurrent updates serialize cleanly.
     *
     * <p>Closing a non-system account with a non-zero balance is rejected with
     * {@link BusinessRuleException} ({@code ACCOUNT_NON_ZERO_BALANCE}); {@code FROZEN} remains
     * allowed on funded accounts. The optional {@code reason} parameter is validated and accepted
     * for forward compatibility, intentionally omitted from application logs for free-text/PII
     * hygiene, and will be persisted to immutable {@code audit_logs} in Issue #25.</p>
     */
    public Account updateAccountStatus(
            UUID accountId,
            UUID adminUserId,
            AccountStatus targetStatus,
            String reason
    ) {
        Objects.requireNonNull(accountId, "accountId must not be null");
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        Objects.requireNonNull(targetStatus, "targetStatus must not be null");

        StatusChangeResult result = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Account account = accountRepository.findByIdForUpdate(accountId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "ACCOUNT_NOT_FOUND",
                            "Account " + accountId + " was not found."
                    ));

            if (account.isSystemAccount()) {
                throw new BusinessRuleException(
                        "SYSTEM_ACCOUNT_IMMUTABLE_STATUS",
                        "System Account Status Immutable",
                        "Platform system accounts cannot be frozen or closed."
                );
            }

            AccountStatus previousStatus = account.getStatus();
            account.updateStatus(targetStatus);
            Account saved = accountRepository.saveAndFlush(account);
            return new StatusChangeResult(saved, previousStatus);
        }));

        // Forward audit event strictly outside the DB transaction so no connection is held across HTTP I/O.
        Account saved = result.saved();
        boolean hasReason = reason != null && !reason.isBlank();
        Map<String, Object> auditMetadata = new LinkedHashMap<>();
        auditMetadata.put("accountNumber", saved.getAccountNumber());
        auditMetadata.put("fromStatus", result.previousStatus().name());
        auditMetadata.put("toStatus", saved.getStatus().name());
        auditMetadata.put("version", saved.getVersion());
        if (hasReason) {
            auditMetadata.put("reason", reason.trim());
        }
        auditClient.record(
                adminUserId,
                "ROLE_ADMIN",
                "ACCOUNT_STATUS_UPDATED",
                "ACCOUNT",
                saved.getId(),
                auditMetadata
        );
        log.info("Updated account status [accountId={}, adminUserId={}, fromStatus={}, toStatus={}, version={}, hasReason={}]",
                saved.getId(), adminUserId, result.previousStatus(), saved.getStatus(), saved.getVersion(), hasReason);
        return saved;
    }

    private record StatusChangeResult(Account saved, AccountStatus previousStatus) {
    }

    /**
     * Looks up any account by ID without ownership filtering (for authenticated internal S2S flows).
     */
    @Transactional(readOnly = true)
    public Account getAccountById(UUID accountId) {
        Objects.requireNonNull(accountId, "accountId must not be null");
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "ACCOUNT_NOT_FOUND",
                        "Account " + accountId + " was not found."
                ));
    }

    /**
     * Looks up a seeded platform system account for the requested currency.
     */
    @Transactional(readOnly = true)
    public Account getSystemAccount(AccountType accountType, String currency) {
        Objects.requireNonNull(accountType, "accountType must not be null");
        if (!accountType.isSystemAccount()) {
            throw new IllegalArgumentException("Account type " + accountType + " is not a system account");
        }
        String normalizedCurrency = normalizeOrDefaultCurrency(currency);
        return accountRepository.findByAccountTypeAndCurrency(accountType, normalizedCurrency)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "SYSTEM_ACCOUNT_NOT_FOUND",
                        "System account " + accountType + " for currency " + normalizedCurrency + " was not found."
                ));
    }

    private String normalizeOrDefaultCurrency(String currency) {
        String candidate = (currency == null || currency.isBlank())
                ? provisioningProperties.defaultCurrency()
                : currency;
        return Account.normalizeCurrency(candidate);
    }

    private static boolean isUniqueViolation(DataIntegrityViolationException ex, String... constraintNames) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                for (String name : constraintNames) {
                    if (lower.contains(name.toLowerCase(Locale.ROOT))) {
                        return true;
                    }
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}

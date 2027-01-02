package com.payflow.ledger.service;

import com.payflow.account.security.RoleName;
import com.payflow.account.service.AccountService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.web.PagedResponse;
import com.payflow.ledger.api.LedgerStatementEntryResponse;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.repository.LedgerEntryRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only query service for chronological, filterable, paginated account ledger statements.
 * Reuses {@link AccountService#getAccountForCaller} to enforce strict ownership authorization
 * (with read-all access for {@code ROLE_ADMIN} and {@code ROLE_AUDITOR}).
 */
@Service
public class LedgerQueryService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    static final Instant MIN_BOUND = Instant.parse("1970-01-01T00:00:00Z");
    static final Instant MAX_BOUND = Instant.parse("9999-12-31T23:59:59Z");

    private final AccountService accountService;
    private final LedgerEntryRepository ledgerEntryRepository;

    public LedgerQueryService(
            AccountService accountService,
            LedgerEntryRepository ledgerEntryRepository
    ) {
        this.accountService = Objects.requireNonNull(accountService, "accountService must not be null");
        this.ledgerEntryRepository = Objects.requireNonNull(
                ledgerEntryRepository, "ledgerEntryRepository must not be null");
    }

    /**
     * Returns a paginated immutable ledger statement ordered {@code created_at DESC, id DESC}.
     * Page sizes exceeding {@value #MAX_PAGE_SIZE} are capped cleanly at {@value #MAX_PAGE_SIZE}.
     */
    @Transactional(readOnly = true)
    public PagedResponse<LedgerStatementEntryResponse> getAccountStatement(
            UUID accountId,
            UUID callerUserId,
            Set<RoleName> callerRoles,
            Instant from,
            Instant to,
            LedgerDirection direction,
            int page,
            int size
    ) {
        Objects.requireNonNull(accountId, "accountId must not be null");
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");

        if (page < 0) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page index must be zero or greater.");
        }
        if (size < 1) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page size must be at least 1.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessRuleException(
                    "INVALID_DATE_RANGE",
                    "Invalid Date Range",
                    "Query parameter 'from' must not be after 'to'."
            );
        }

        // Enforces 404 (missing account) and 403 (cross-user unless ROLE_ADMIN / ROLE_AUDITOR).
        accountService.getAccountForCaller(accountId, callerUserId, callerRoles);

        int effectiveSize = Math.min(size, MAX_PAGE_SIZE);
        Instant effectiveFrom = from != null ? from : MIN_BOUND;
        Instant effectiveTo = to != null ? to : MAX_BOUND;
        PageRequest pageable = PageRequest.of(page, effectiveSize);

        Page<LedgerStatementEntryResponse> result = direction == null
                ? ledgerEntryRepository.findStatementEntries(accountId, effectiveFrom, effectiveTo, pageable)
                : ledgerEntryRepository.findStatementEntriesByDirection(
                        accountId, effectiveFrom, effectiveTo, direction, pageable);

        return PagedResponse.from(result);
    }
}

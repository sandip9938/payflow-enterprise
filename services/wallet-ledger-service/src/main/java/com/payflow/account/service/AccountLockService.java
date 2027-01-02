package com.payflow.account.service;

import com.payflow.account.domain.Account;
import com.payflow.account.repository.AccountRepository;
import com.payflow.common.exception.ResourceNotFoundException;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Acquires PostgreSQL {@code PESSIMISTIC_WRITE} ({@code FOR UPDATE}) row locks on accounts in
 * deterministic unsigned ascending {@code account.id} order (matching PostgreSQL's {@code uuid}
 * ordering) to eliminate AB/BA deadlocks across concurrent money movements.
 */
@Service
public class AccountLockService {

    /**
     * Matches PostgreSQL unsigned byte-order {@code uuid} comparison, avoiding Java's signed
     * {@link UUID#compareTo(UUID)} pitfall on high-bit UUIDs ({@code >= 0x80000000-...}).
     */
    static final Comparator<UUID> UNSIGNED_UUID_ORDER = (left, right) -> {
        int msb = Long.compareUnsigned(left.getMostSignificantBits(), right.getMostSignificantBits());
        return msb != 0 ? msb : Long.compareUnsigned(left.getLeastSignificantBits(), right.getLeastSignificantBits());
    };

    private final AccountRepository accountRepository;

    public AccountLockService(AccountRepository accountRepository) {
        this.accountRepository = Objects.requireNonNull(accountRepository, "accountRepository must not be null");
    }

    /**
     * Locks all unique accounts in ascending UUID order inside the caller's active transaction.
     *
     * @throws ResourceNotFoundException if one or more requested accounts do not exist
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<UUID, Account> lockAccounts(Collection<UUID> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            throw new IllegalArgumentException("accountIds must not be null or empty");
        }

        List<UUID> sortedIds = accountIds.stream()
                .map(id -> Objects.requireNonNull(id, "accountId must not be null"))
                .distinct()
                .sorted(UNSIGNED_UUID_ORDER)
                .toList();

        List<Account> lockedAccounts = accountRepository.findAllByIdInOrderByIdAscForUpdate(sortedIds);

        Map<UUID, Account> byId = new LinkedHashMap<>(lockedAccounts.size());
        for (Account account : lockedAccounts) {
            byId.put(account.getId(), account);
        }

        if (byId.size() != sortedIds.size()) {
            List<UUID> missingIds = sortedIds.stream()
                    .filter(id -> !byId.containsKey(id))
                    .toList();
            throw new ResourceNotFoundException(
                    "ACCOUNT_NOT_FOUND",
                    "Account(s) not found: " + missingIds
            );
        }

        return byId;
    }
}

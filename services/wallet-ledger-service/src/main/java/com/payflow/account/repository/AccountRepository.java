package com.payflow.account.repository;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountType;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for wallet and platform system accounts.
 */
public interface AccountRepository extends JpaRepository<Account, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id IN :ids ORDER BY a.id ASC")
    List<Account> findAllByIdInOrderByIdAscForUpdate(@Param("ids") List<UUID> ids);

    Optional<Account> findByAccountNumber(String accountNumber);

    Optional<Account> findByOwnerUserIdAndAccountTypeAndCurrency(
            UUID ownerUserId,
            AccountType accountType,
            String currency
    );

    Optional<Account> findByMerchantIdAndAccountTypeAndCurrency(
            UUID merchantId,
            AccountType accountType,
            String currency
    );

    Optional<Account> findByAccountTypeAndCurrency(AccountType accountType, String currency);

    List<Account> findAllByOwnerUserIdOrderByCreatedAtAscIdAsc(UUID ownerUserId);

    boolean existsByOwnerUserIdAndAccountTypeAndCurrency(
            UUID ownerUserId,
            AccountType accountType,
            String currency
    );
}

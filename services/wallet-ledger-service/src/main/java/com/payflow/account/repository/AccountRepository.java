package com.payflow.account.repository;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence gateway for wallet and platform system accounts.
 */
public interface AccountRepository extends JpaRepository<Account, UUID> {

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

    List<Account> findAllByOwnerUserIdOrderByCreatedAtAsc(UUID ownerUserId);

    boolean existsByOwnerUserIdAndAccountTypeAndCurrency(
            UUID ownerUserId,
            AccountType accountType,
            String currency
    );
}

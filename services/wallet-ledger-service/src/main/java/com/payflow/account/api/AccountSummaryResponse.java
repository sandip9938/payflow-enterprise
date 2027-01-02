package com.payflow.account.api;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Summary representation of a provisioned wallet or system account.
 */
public record AccountSummaryResponse(
        UUID id,
        String accountNumber,
        UUID ownerUserId,
        UUID merchantId,
        AccountType accountType,
        String currency,
        BigDecimal balance,
        AccountStatus status,
        Long version,
        Instant createdAt
) {
    public static AccountSummaryResponse from(Account account) {
        return new AccountSummaryResponse(
                account.getId(),
                account.getAccountNumber(),
                account.getOwnerUserId(),
                account.getMerchantId(),
                account.getAccountType(),
                account.getCurrency(),
                account.getBalance(),
                account.getStatus(),
                account.getVersion(),
                account.getCreatedAt()
        );
    }
}

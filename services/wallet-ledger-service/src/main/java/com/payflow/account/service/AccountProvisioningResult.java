package com.payflow.account.service;

import com.payflow.account.domain.Account;
import java.util.Objects;

/**
 * Outcome of an idempotent wallet provisioning request.
 *
 * @param account the newly created or pre-existing wallet account
 * @param created {@code true} if this call created the wallet, {@code false} if it already existed
 */
public record AccountProvisioningResult(Account account, boolean created) {

    public AccountProvisioningResult {
        Objects.requireNonNull(account, "account must not be null");
    }
}

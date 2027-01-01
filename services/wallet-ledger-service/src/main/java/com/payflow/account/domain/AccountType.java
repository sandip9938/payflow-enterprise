package com.payflow.account.domain;

/**
 * Supported ledger account classifications matching {@code chk_accounts_account_type}.
 */
public enum AccountType {
    PERSONAL(false),
    MERCHANT(false),
    SYSTEM_CLEARING(true),
    SYSTEM_FEE_REVENUE(true),
    SYSTEM_SETTLEMENT(true);

    private final boolean systemAccount;

    AccountType(boolean systemAccount) {
        this.systemAccount = systemAccount;
    }

    /**
     * Returns {@code true} for platform-owned clearing, fee revenue, and settlement accounts.
     */
    public boolean isSystemAccount() {
        return systemAccount;
    }
}

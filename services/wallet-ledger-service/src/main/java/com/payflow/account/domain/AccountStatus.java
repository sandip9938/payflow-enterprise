package com.payflow.account.domain;

/**
 * Operational lifecycle state of a wallet or system account matching {@code chk_accounts_status}.
 */
public enum AccountStatus {
    ACTIVE,
    FROZEN,
    CLOSED
}

package com.payflow.ledger.domain;

/**
 * Double-entry accounting posting direction matching {@code chk_ledger_entries_direction}.
 *
 * <p>Under PayFlow's liability wallet model, {@link #CREDIT} increases an account balance
 * and {@link #DEBIT} decreases it.</p>
 */
public enum LedgerDirection {
    DEBIT,
    CREDIT
}

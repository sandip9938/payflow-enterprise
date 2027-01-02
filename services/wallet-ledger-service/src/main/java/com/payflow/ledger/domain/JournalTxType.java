package com.payflow.ledger.domain;

/**
 * Supported immutable journal transaction classifications matching
 * {@code chk_journal_transactions_tx_type}.
 */
public enum JournalTxType {
    DEPOSIT,
    P2P_TRANSFER,
    MERCHANT_PAYMENT,
    REFUND,
    REVERSAL,
    SETTLEMENT
}

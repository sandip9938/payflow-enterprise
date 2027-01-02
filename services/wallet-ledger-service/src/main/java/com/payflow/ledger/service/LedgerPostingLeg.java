package com.payflow.ledger.service;

import com.payflow.ledger.domain.LedgerDirection;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Single proposed double-entry leg within a {@link LedgerPostingCommand}.
 */
public record LedgerPostingLeg(
        UUID accountId,
        LedgerDirection direction,
        BigDecimal amount
) {
}

package com.payflow.ledger.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable summary returned by {@link ReconciliationService#reconcile()}.
 */
public record ReconciliationReport(
        Status status,
        Instant checkedAt,
        int currenciesChecked,
        int journalsChecked,
        int accountsChecked,
        List<CurrencyBalanceSummary> currencySummaries,
        List<Discrepancy> discrepancies
) {

    public enum Status {
        HEALTHY,
        DISCREPANCIES_FOUND
    }

    public enum DiscrepancyType {
        CURRENCY_IMBALANCE,
        JOURNAL_IMBALANCE,
        ACCOUNT_BALANCE_DRIFT
    }

    public record CurrencyBalanceSummary(
            String currency,
            BigDecimal totalDebits,
            BigDecimal totalCredits,
            BigDecimal difference,
            boolean balanced
    ) {
    }

    public record Discrepancy(
            DiscrepancyType type,
            String currency,
            UUID entityId,
            String referenceCode,
            BigDecimal expected,
            BigDecimal actual,
            BigDecimal difference,
            String detail
    ) {
    }
}

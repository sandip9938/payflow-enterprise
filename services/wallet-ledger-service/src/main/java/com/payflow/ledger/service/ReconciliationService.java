package com.payflow.ledger.service;

import com.payflow.common.util.MoneyUtils;
import com.payflow.ledger.service.ReconciliationReport.CurrencyBalanceSummary;
import com.payflow.ledger.service.ReconciliationReport.Discrepancy;
import com.payflow.ledger.service.ReconciliationReport.DiscrepancyType;
import com.payflow.ledger.service.ReconciliationReport.Status;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies the three mathematical invariants of the double-entry ledger:
 * <ol>
 *   <li>Global {@code SUM(DEBIT) == SUM(CREDIT)} per currency.</li>
 *   <li>Per-journal {@code SUM(DEBIT) == SUM(CREDIT)} with at least 2 legs.</li>
 *   <li>Every account's cached {@code accounts.balance == SUM(CREDIT) - SUM(DEBIT)}.</li>
 * </ol>
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private static final String CURRENCY_TOTALS_SQL = """
            SELECT j.currency,
                   COALESCE(SUM(CASE WHEN e.direction = 'DEBIT' THEN e.amount ELSE 0 END), 0) AS total_debits,
                   COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount ELSE 0 END), 0) AS total_credits
            FROM journal_transactions j
            LEFT JOIN ledger_entries e ON e.journal_id = j.id
            GROUP BY j.currency
            ORDER BY j.currency ASC
            """;

    private static final String JOURNAL_COUNT_SQL = "SELECT COUNT(*) FROM journal_transactions";

    private static final String IMBALANCED_JOURNALS_SQL = """
            SELECT j.id,
                   j.reference_code,
                   j.currency,
                   COUNT(e.id) AS leg_count,
                   COALESCE(SUM(CASE WHEN e.direction = 'DEBIT' THEN e.amount ELSE 0 END), 0) AS total_debits,
                   COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount ELSE 0 END), 0) AS total_credits
            FROM journal_transactions j
            LEFT JOIN ledger_entries e ON e.journal_id = j.id
            GROUP BY j.id, j.reference_code, j.currency
            HAVING COUNT(e.id) < 2
                OR COALESCE(SUM(CASE WHEN e.direction = 'DEBIT' THEN e.amount ELSE 0 END), 0)
                   <> COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount ELSE 0 END), 0)
            ORDER BY j.created_at ASC, j.id ASC
            """;

    private static final String ACCOUNT_COUNT_SQL = "SELECT COUNT(*) FROM accounts";

    private static final String ACCOUNT_DRIFT_SQL = """
            SELECT a.id,
                   a.account_number,
                   a.currency,
                   a.balance AS cached_balance,
                   COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount ELSE -e.amount END), 0) AS expected_balance
            FROM accounts a
            LEFT JOIN ledger_entries e ON e.account_id = a.id
            GROUP BY a.id, a.account_number, a.currency, a.balance
            HAVING a.balance <> COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount ELSE -e.amount END), 0)
            ORDER BY a.account_number ASC
            """;

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public ReconciliationService(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Scheduled(cron = "${payflow.reconciliation.cron:0 0 2 * * *}", zone = "UTC")
    public void scheduledReconciliation() {
        ReconciliationReport report = reconcile();
        if (report.status() == Status.HEALTHY) {
            log.info("Scheduled ledger reconciliation HEALTHY [currencies={}, journals={}, accounts={}]",
                    report.currenciesChecked(), report.journalsChecked(), report.accountsChecked());
        } else {
            log.error("Scheduled ledger reconciliation found discrepancies [count={}, currencies={}, journals={}, accounts={}]",
                    report.discrepancies().size(), report.currenciesChecked(),
                    report.journalsChecked(), report.accountsChecked());
        }
    }

    @Transactional(readOnly = true)
    public ReconciliationReport reconcile() {
        Instant checkedAt = Instant.now(clock);
        List<Discrepancy> discrepancies = new ArrayList<>();

        // 1. Global SUM(DEBIT) == SUM(CREDIT) per currency
        List<CurrencyBalanceSummary> currencySummaries = jdbcTemplate.query(CURRENCY_TOTALS_SQL, (rs, rowNum) -> {
            String currency = rs.getString("currency");
            BigDecimal debits = MoneyUtils.normalize(rs.getBigDecimal("total_debits"));
            BigDecimal credits = MoneyUtils.normalize(rs.getBigDecimal("total_credits"));
            BigDecimal diff = MoneyUtils.normalize(credits.subtract(debits));
            boolean balanced = diff.signum() == 0;
            if (!balanced) {
                discrepancies.add(new Discrepancy(
                        DiscrepancyType.CURRENCY_IMBALANCE,
                        currency,
                        null,
                        null,
                        debits,
                        credits,
                        diff,
                        "Global SUM(DEBIT) != SUM(CREDIT) for currency " + currency
                ));
            }
            return new CurrencyBalanceSummary(currency, debits, credits, diff, balanced);
        });

        // 2. Per-journal balance check (SUM(DEBIT) == SUM(CREDIT) and >= 2 legs)
        Integer journalsCountObj = jdbcTemplate.queryForObject(JOURNAL_COUNT_SQL, Integer.class);
        int journalsChecked = journalsCountObj == null ? 0 : journalsCountObj;
        jdbcTemplate.query(IMBALANCED_JOURNALS_SQL, rs -> {
            UUID journalId = rs.getObject("id", UUID.class);
            String refCode = rs.getString("reference_code");
            String currency = rs.getString("currency");
            long legCount = rs.getLong("leg_count");
            BigDecimal debits = MoneyUtils.normalize(rs.getBigDecimal("total_debits"));
            BigDecimal credits = MoneyUtils.normalize(rs.getBigDecimal("total_credits"));
            BigDecimal diff = MoneyUtils.normalize(credits.subtract(debits));
            String detail = legCount < 2
                    ? "Journal has fewer than 2 ledger entries (legs=" + legCount + ")"
                    : "Journal SUM(DEBIT) != SUM(CREDIT)";
            discrepancies.add(new Discrepancy(
                    DiscrepancyType.JOURNAL_IMBALANCE,
                    currency,
                    journalId,
                    refCode,
                    debits,
                    credits,
                    diff,
                    detail
            ));
        });

        // 3. Per-account cached balance check (accounts.balance == SUM(CREDIT) - SUM(DEBIT))
        Integer accountsCountObj = jdbcTemplate.queryForObject(ACCOUNT_COUNT_SQL, Integer.class);
        int accountsChecked = accountsCountObj == null ? 0 : accountsCountObj;
        jdbcTemplate.query(ACCOUNT_DRIFT_SQL, rs -> {
            UUID accountId = rs.getObject("id", UUID.class);
            String accountNumber = rs.getString("account_number");
            String currency = rs.getString("currency");
            BigDecimal cached = MoneyUtils.normalize(rs.getBigDecimal("cached_balance"));
            BigDecimal expected = MoneyUtils.normalize(rs.getBigDecimal("expected_balance"));
            BigDecimal diff = MoneyUtils.normalize(cached.subtract(expected));
            discrepancies.add(new Discrepancy(
                    DiscrepancyType.ACCOUNT_BALANCE_DRIFT,
                    currency,
                    accountId,
                    accountNumber,
                    expected,
                    cached,
                    diff,
                    "Cached accounts.balance differs from SUM(CREDIT) - SUM(DEBIT)"
            ));
        });

        Status status = discrepancies.isEmpty() ? Status.HEALTHY : Status.DISCREPANCIES_FOUND;
        return new ReconciliationReport(
                status,
                checkedAt,
                currencySummaries.size(),
                journalsChecked,
                accountsChecked,
                List.copyOf(currencySummaries),
                List.copyOf(discrepancies)
        );
    }
}

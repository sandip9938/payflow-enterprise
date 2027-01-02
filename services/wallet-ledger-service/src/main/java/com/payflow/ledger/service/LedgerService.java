package com.payflow.ledger.service;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.repository.AccountRepository;
import com.payflow.account.service.AccountLockService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.util.MoneyUtils;
import com.payflow.ledger.domain.JournalTransaction;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.domain.LedgerEntry;
import com.payflow.ledger.repository.JournalTransactionRepository;
import com.payflow.ledger.repository.LedgerEntryRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pure double-entry accounting core that validates and posts immutable, balanced journal
 * transactions under deterministic ascending {@code PESSIMISTIC_WRITE} account locks.
 *
 * <p>All failures throw runtime exceptions so Spring rolls back {@code journal_transactions},
 * {@code ledger_entries}, and {@code accounts} updates atomically with zero partial writes.</p>
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);
    private static final int MIN_JOURNAL_LEGS = 2;
    private static final String REFERENCE_CODE_UNIQUE_CONSTRAINT = "uk_journal_transactions_reference_code";

    private final AccountLockService accountLockService;
    private final AccountRepository accountRepository;
    private final JournalTransactionRepository journalTransactionRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final Clock clock;

    public LedgerService(
            AccountLockService accountLockService,
            AccountRepository accountRepository,
            JournalTransactionRepository journalTransactionRepository,
            LedgerEntryRepository ledgerEntryRepository,
            Clock clock
    ) {
        this.accountLockService = Objects.requireNonNull(accountLockService, "accountLockService must not be null");
        this.accountRepository = Objects.requireNonNull(accountRepository, "accountRepository must not be null");
        this.journalTransactionRepository = Objects.requireNonNull(
                journalTransactionRepository, "journalTransactionRepository must not be null");
        this.ledgerEntryRepository = Objects.requireNonNull(
                ledgerEntryRepository, "ledgerEntryRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Atomically validates, locks affected accounts in ascending UUID order, applies balance
     * mutations, posts an immutable {@link JournalTransaction} and append-only {@link LedgerEntry}
     * rows, and flushes updated {@code accounts.balance} values.
     *
     * <p>Entry timestamps are truncated to microsecond precision and incremented per leg by
     * 1 &mu;s to preserve deterministic statement ordering in PostgreSQL {@code TIMESTAMPTZ}
     * for multi-leg same-account journals.</p>
     */
    @Transactional
    public LedgerPostingResult post(LedgerPostingCommand command) {
        Objects.requireNonNull(command, "command must not be null");

        String referenceCode = validateReferenceCode(command.referenceCode());
        if (command.txType() == null) {
            throw new BusinessRuleException("INVALID_TX_TYPE", "Transaction type is required.");
        }
        String currency = validateCurrency(command.currency());
        String description = validateDescription(command.description());
        List<NormalizedLeg> legs = validateAndNormalizeLegs(command.legs());

        if (command.originalJournalId() != null) {
            JournalTransaction originalJournal = journalTransactionRepository.findById(command.originalJournalId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "ORIGINAL_JOURNAL_NOT_FOUND",
                            "Original journal transaction " + command.originalJournalId() + " was not found."
                    ));
            if (!currency.equals(originalJournal.getCurrency())) {
                throw new BusinessRuleException(
                        "CURRENCY_MISMATCH",
                        "Currency Mismatch",
                        "Journal currency " + currency + " does not match original journal currency "
                                + originalJournal.getCurrency() + "."
                );
            }
        }

        if (journalTransactionRepository.existsByReferenceCode(referenceCode)) {
            throw new ConflictException(
                    "DUPLICATE_JOURNAL_REFERENCE",
                    "Duplicate Journal Reference",
                    "Journal transaction with reference code '" + referenceCode + "' already exists."
            );
        }

        List<UUID> accountIds = legs.stream().map(NormalizedLeg::accountId).toList();
        Map<UUID, Account> lockedAccounts = accountLockService.lockAccounts(accountIds);

        for (Account account : lockedAccounts.values()) {
            if (!currency.equals(account.getCurrency())) {
                throw new BusinessRuleException(
                        "CURRENCY_MISMATCH",
                        "Currency Mismatch",
                        "Account " + account.getId() + " currency " + account.getCurrency()
                                + " does not match journal currency " + currency + "."
                );
            }
            if (account.getStatus() != AccountStatus.ACTIVE) {
                throw new BusinessRuleException(
                        "ACCOUNT_NOT_ACTIVE",
                        "Account Not Active",
                        "Account " + account.getId() + " must be ACTIVE to post ledger entries (status: "
                                + account.getStatus() + ")."
                );
            }
        }

        Instant postedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        List<AppliedLeg> appliedLegs = new ArrayList<>(legs.size());
        for (int i = 0; i < legs.size(); i++) {
            NormalizedLeg leg = legs.get(i);
            Account account = lockedAccounts.get(leg.accountId());
            BigDecimal balanceAfter = leg.direction() == LedgerDirection.CREDIT
                    ? account.credit(leg.amount())
                    : account.debit(leg.amount());
            appliedLegs.add(new AppliedLeg(
                    account.getId(),
                    leg.direction(),
                    leg.amount(),
                    balanceAfter,
                    postedAt.plus(i, ChronoUnit.MICROS)
            ));
        }

        JournalTransaction journal = persistJournal(
                new JournalTransaction(
                        referenceCode,
                        command.txType(),
                        currency,
                        description,
                        command.originalJournalId(),
                        command.createdBy(),
                        postedAt
                )
        );

        List<LedgerEntry> entries = new ArrayList<>(appliedLegs.size());
        for (AppliedLeg applied : appliedLegs) {
            entries.add(new LedgerEntry(
                    journal.getId(),
                    applied.accountId(),
                    applied.direction(),
                    applied.amount(),
                    applied.balanceAfter(),
                    applied.createdAt()
            ));
        }

        List<LedgerEntry> persistedEntries = ledgerEntryRepository.saveAllAndFlush(entries);
        accountRepository.saveAllAndFlush(lockedAccounts.values());

        log.info("Posted journal transaction [journalId={}, referenceCode={}, txType={}, currency={}, legCount={}]",
                journal.getId(), journal.getReferenceCode(), journal.getTxType(), currency, persistedEntries.size());
        return new LedgerPostingResult(journal, persistedEntries);
    }

    private JournalTransaction persistJournal(JournalTransaction journal) {
        try {
            return journalTransactionRepository.saveAndFlush(journal);
        } catch (DataIntegrityViolationException ex) {
            if (containsConstraint(ex, REFERENCE_CODE_UNIQUE_CONSTRAINT)) {
                throw new ConflictException(
                        "DUPLICATE_JOURNAL_REFERENCE",
                        "Duplicate Journal Reference",
                        "Journal transaction with reference code '" + journal.getReferenceCode() + "' already exists."
                );
            }
            throw ex;
        }
    }

    private static List<NormalizedLeg> validateAndNormalizeLegs(List<LedgerPostingLeg> legs) {
        if (legs == null || legs.size() < MIN_JOURNAL_LEGS) {
            throw new BusinessRuleException(
                    "INSUFFICIENT_JOURNAL_LEGS",
                    "Invalid Journal Entry",
                    "A journal transaction must contain at least " + MIN_JOURNAL_LEGS + " legs."
            );
        }

        BigDecimal debitTotal = MoneyUtils.normalize(BigDecimal.ZERO);
        BigDecimal creditTotal = MoneyUtils.normalize(BigDecimal.ZERO);
        List<NormalizedLeg> normalizedLegs = new ArrayList<>(legs.size());

        for (LedgerPostingLeg leg : legs) {
            if (leg == null || leg.accountId() == null) {
                throw new BusinessRuleException(
                        "INVALID_JOURNAL_LEG",
                        "Invalid Journal Leg",
                        "Each journal leg must specify an accountId."
                );
            }
            if (leg.direction() == null) {
                throw new BusinessRuleException(
                        "INVALID_JOURNAL_LEG",
                        "Invalid Journal Leg",
                        "Each journal leg must specify a direction (DEBIT or CREDIT)."
                );
            }
            BigDecimal normalizedAmount;
            try {
                normalizedAmount = MoneyUtils.requirePositive(leg.amount(), "amount");
            } catch (IllegalArgumentException ex) {
                throw new BusinessRuleException(
                        "INVALID_LEDGER_AMOUNT",
                        "Invalid Ledger Amount",
                        ex.getMessage()
                );
            }

            if (leg.direction() == LedgerDirection.DEBIT) {
                debitTotal = debitTotal.add(normalizedAmount);
            } else {
                creditTotal = creditTotal.add(normalizedAmount);
            }
            normalizedLegs.add(new NormalizedLeg(leg.accountId(), leg.direction(), normalizedAmount));
        }

        if (debitTotal.compareTo(creditTotal) != 0) {
            throw new BusinessRuleException(
                    "UNBALANCED_JOURNAL",
                    "Unbalanced Journal",
                    "Journal debits (" + debitTotal + ") must equal credits (" + creditTotal + ")."
            );
        }

        return normalizedLegs;
    }

    private static String validateReferenceCode(String referenceCode) {
        if (referenceCode == null || referenceCode.isBlank()) {
            throw new BusinessRuleException("INVALID_REFERENCE_CODE", "Journal reference code must not be blank.");
        }
        String trimmed = referenceCode.trim();
        if (trimmed.length() > JournalTransaction.MAX_REFERENCE_CODE_LENGTH) {
            throw new BusinessRuleException(
                    "INVALID_REFERENCE_CODE",
                    "Journal reference code must not exceed " + JournalTransaction.MAX_REFERENCE_CODE_LENGTH + " characters."
            );
        }
        return trimmed;
    }

    private static String validateCurrency(String currency) {
        try {
            return JournalTransaction.normalizeCurrency(currency);
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException("INVALID_CURRENCY", "Invalid Currency", ex.getMessage());
        }
    }

    private static String validateDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.length() > JournalTransaction.MAX_DESCRIPTION_LENGTH) {
            throw new BusinessRuleException(
                    "INVALID_DESCRIPTION",
                    "Journal description must not exceed " + JournalTransaction.MAX_DESCRIPTION_LENGTH + " characters."
            );
        }
        return trimmed;
    }

    private static boolean containsConstraint(DataIntegrityViolationException ex, String constraintName) {
        Throwable cursor = ex;
        String target = constraintName.toLowerCase(Locale.ROOT);
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(target)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private record NormalizedLeg(UUID accountId, LedgerDirection direction, BigDecimal amount) {
    }

    private record AppliedLeg(
            UUID accountId,
            LedgerDirection direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            Instant createdAt
    ) {
    }
}

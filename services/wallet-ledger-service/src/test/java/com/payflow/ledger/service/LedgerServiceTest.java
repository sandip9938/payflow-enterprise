package com.payflow.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.payflow.account.domain.Account;
import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.repository.AccountRepository;
import com.payflow.account.service.AccountLockService;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.ledger.domain.JournalTransaction;
import com.payflow.ledger.domain.JournalTxType;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.domain.LedgerEntry;
import com.payflow.ledger.repository.JournalTransactionRepository;
import com.payflow.ledger.repository.LedgerEntryRepository;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class LedgerServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-02T08:00:00Z");

    @Mock
    private AccountLockService accountLockService;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private JournalTransactionRepository journalTransactionRepository;

    @Mock
    private LedgerEntryRepository ledgerEntryRepository;

    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        ledgerService = new LedgerService(
                accountLockService,
                accountRepository,
                journalTransactionRepository,
                ledgerEntryRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void ledgerRepositoriesExposeNoUpdateOrDeleteMethods() {
        for (Class<?> repo : List.of(JournalTransactionRepository.class, LedgerEntryRepository.class)) {
            List<String> methodNames = Arrays.stream(repo.getMethods()).map(Method::getName).toList();
            assertThat(methodNames)
                    .noneMatch(name -> name.toLowerCase().contains("delete"))
                    .noneMatch(name -> name.toLowerCase().contains("update"))
                    .noneMatch(name -> name.toLowerCase().contains("remove"));
        }
    }

    @Test
    void postValidatesLegCountPositiveAmountsBalanceAndHeaderFieldsBeforeLocking() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        // Fewer than 2 legs
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-1", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("10.00"))))),
                "INSUFFICIENT_JOURNAL_LEGS");

        // Zero / negative / excessive scale amounts
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-2", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, BigDecimal.ZERO),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, BigDecimal.ZERO)))),
                "INVALID_LEDGER_AMOUNT");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-3", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("-5.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("-5.00"))))),
                "INVALID_LEDGER_AMOUNT");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-4", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("1.00001")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("1.00001"))))),
                "INVALID_LEDGER_AMOUNT");

        // Unbalanced journal
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-5", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("100.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("99.99"))))),
                "UNBALANCED_JOURNAL");

        // Invalid header fields
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "   ", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_REFERENCE_CODE");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-6", null, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_TX_TYPE");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-7", JournalTxType.P2P_TRANSFER, "IN", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_CURRENCY");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "X".repeat(JournalTransaction.MAX_REFERENCE_CODE_LENGTH + 1),
                JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_REFERENCE_CODE");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-DESC", JournalTxType.P2P_TRANSFER, "INR",
                "d".repeat(JournalTransaction.MAX_DESCRIPTION_LENGTH + 1), null, null,
                List.of(
                        new LedgerPostingLeg(a, LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_DESCRIPTION");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-NULL-LEG", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                Arrays.asList(null, new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_JOURNAL_LEG");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-NULL-ACC", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(null, LedgerDirection.DEBIT, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_JOURNAL_LEG");

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-NULL-DIR", JournalTxType.P2P_TRANSFER, "INR", null, null, null,
                List.of(
                        new LedgerPostingLeg(a, null, new BigDecimal("10.00")),
                        new LedgerPostingLeg(b, LedgerDirection.CREDIT, new BigDecimal("10.00"))))),
                "INVALID_JOURNAL_LEG");

        verifyNoInteractions(accountLockService, ledgerEntryRepository, accountRepository);
    }

    @Test
    void postRejectsDuplicateReferenceMissingOriginalJournalCurrencyMismatchFrozenAndInsufficientFunds() {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID missingOriginalId = UUID.randomUUID();

        List<LedgerPostingLeg> legs = List.of(
                new LedgerPostingLeg(aliceId, LedgerDirection.DEBIT, new BigDecimal("50.00")),
                new LedgerPostingLeg(bobId, LedgerDirection.CREDIT, new BigDecimal("50.00"))
        );

        when(journalTransactionRepository.findById(missingOriginalId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-ORIG", JournalTxType.REFUND, "INR", null, missingOriginalId, null, legs)))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("errorCode")
                .isEqualTo("ORIGINAL_JOURNAL_NOT_FOUND");

        // Cross-currency originalJournalId (USD original vs INR refund)
        UUID usdOriginalId = UUID.randomUUID();
        JournalTransaction usdOriginal = new JournalTransaction(
                "ORIG-USD-1", JournalTxType.MERCHANT_PAYMENT, "USD", null, null, null, FIXED_NOW);
        ReflectionTestUtils.setField(usdOriginal, "id", usdOriginalId);
        when(journalTransactionRepository.findById(usdOriginalId)).thenReturn(Optional.of(usdOriginal));
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-ORIG-CUR", JournalTxType.REFUND, "INR", null, usdOriginalId, null, legs)),
                "CURRENCY_MISMATCH");

        when(journalTransactionRepository.existsByReferenceCode("REF-DUP")).thenReturn(true);
        assertThatThrownBy(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-DUP", JournalTxType.P2P_TRANSFER, "INR", null, null, null, legs)))
                .isInstanceOf(ConflictException.class)
                .extracting("errorCode")
                .isEqualTo("DUPLICATE_JOURNAL_REFERENCE");

        // Currency mismatch
        Account aliceUsd = personal(aliceId, "USD", "100.0000", AccountStatus.ACTIVE);
        Account bobInr = personal(bobId, "INR", "0.0000", AccountStatus.ACTIVE);
        when(journalTransactionRepository.existsByReferenceCode("REF-CUR")).thenReturn(false);
        when(accountLockService.lockAccounts(List.of(aliceId, bobId)))
                .thenReturn(mapOf(aliceUsd, bobInr));
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-CUR", JournalTxType.P2P_TRANSFER, "INR", null, null, null, legs)),
                "CURRENCY_MISMATCH");

        // Frozen account
        Account aliceFrozen = personal(aliceId, "INR", "100.0000", AccountStatus.FROZEN);
        when(journalTransactionRepository.existsByReferenceCode("REF-FRZ")).thenReturn(false);
        when(accountLockService.lockAccounts(List.of(aliceId, bobId)))
                .thenReturn(mapOf(aliceFrozen, bobInr));
        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-FRZ", JournalTxType.P2P_TRANSFER, "INR", null, null, null, legs)),
                "ACCOUNT_NOT_ACTIVE");

        // Insufficient funds on non-system wallet must fail BEFORE flushing journal_transactions
        Account aliceLow = personal(aliceId, "INR", "49.9999", AccountStatus.ACTIVE);
        when(journalTransactionRepository.existsByReferenceCode("REF-LOW")).thenReturn(false);
        when(accountLockService.lockAccounts(List.of(aliceId, bobId)))
                .thenReturn(mapOf(aliceLow, bobInr));

        assertBusinessRule(() -> ledgerService.post(new LedgerPostingCommand(
                "REF-LOW", JournalTxType.P2P_TRANSFER, "INR", null, null, null, legs)),
                "INSUFFICIENT_FUNDS");
        verify(journalTransactionRepository, never()).saveAndFlush(any());
        verifyNoInteractions(ledgerEntryRepository);
    }

    @Test
    void postMultiLegFeeSplitComputesExactLiabilityBalancesAndSnapshots() {
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID feeId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();

        Account alice = personal(aliceId, "INR", "500.0000", AccountStatus.ACTIVE);
        Account bob = personal(bobId, "INR", "25.0000", AccountStatus.ACTIVE);
        Account fee = new Account(
                "SYS-FEE-REVENUE-INR", null, null, AccountType.SYSTEM_FEE_REVENUE, "INR",
                new BigDecimal("10.0000"), AccountStatus.ACTIVE);
        ReflectionTestUtils.setField(fee, "id", feeId);

        List<LedgerPostingLeg> legs = List.of(
                new LedgerPostingLeg(aliceId, LedgerDirection.DEBIT, new BigDecimal("102.00")),
                new LedgerPostingLeg(bobId, LedgerDirection.CREDIT, new BigDecimal("100.00")),
                new LedgerPostingLeg(feeId, LedgerDirection.CREDIT, new BigDecimal("2.00"))
        );

        when(journalTransactionRepository.existsByReferenceCode("JRN-SPLIT-1")).thenReturn(false);
        when(accountLockService.lockAccounts(List.of(aliceId, bobId, feeId)))
                .thenReturn(mapOf(alice, bob, fee));
        when(journalTransactionRepository.saveAndFlush(any(JournalTransaction.class))).thenAnswer(inv -> {
            JournalTransaction j = inv.getArgument(0);
            ReflectionTestUtils.setField(j, "id", journalId);
            return j;
        });
        when(ledgerEntryRepository.saveAllAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        LedgerPostingResult result = ledgerService.post(new LedgerPostingCommand(
                "JRN-SPLIT-1", JournalTxType.P2P_TRANSFER, "inr", "Fee split transfer", null, aliceId, legs));

        assertThat(result.journal().getId()).isEqualTo(journalId);
        assertThat(result.journal().getCurrency()).isEqualTo("INR");
        assertThat(result.entries()).hasSize(3);

        assertThat(alice.getBalance()).isEqualByComparingTo("398.0000");
        assertThat(bob.getBalance()).isEqualByComparingTo("125.0000");
        assertThat(fee.getBalance()).isEqualByComparingTo("12.0000");

        assertThat(result.entries()).extracting(LedgerEntry::getBalanceAfter)
                .containsExactly(
                        new BigDecimal("398.0000"),
                        new BigDecimal("125.0000"),
                        new BigDecimal("12.0000"));
        assertThat(result.entries()).extracting(LedgerEntry::getCreatedAt)
                .containsExactly(
                        FIXED_NOW,
                        FIXED_NOW.plus(1, ChronoUnit.MICROS),
                        FIXED_NOW.plus(2, ChronoUnit.MICROS));
        verify(accountRepository).saveAllAndFlush(any());
    }

    private static void assertBusinessRule(Runnable action, String expectedCode) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessRuleException.class)
                .extracting("errorCode")
                .isEqualTo(expectedCode);
    }

    private static Account personal(UUID id, String currency, String balance, AccountStatus status) {
        Account account = new Account(
                "PFW-P-" + id.toString().substring(0, 8), UUID.randomUUID(), null,
                AccountType.PERSONAL, currency, new BigDecimal(balance), status);
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }

    private static Map<UUID, Account> mapOf(Account... accounts) {
        Map<UUID, Account> map = new LinkedHashMap<>();
        for (Account account : accounts) {
            map.put(account.getId(), account);
        }
        return map;
    }
}

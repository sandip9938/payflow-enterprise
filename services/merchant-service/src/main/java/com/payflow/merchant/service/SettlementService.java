package com.payflow.merchant.service;

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.util.HashUtils;
import com.payflow.common.util.MoneyUtils;
import com.payflow.merchant.api.dto.SettlementDecisionRequest;
import com.payflow.merchant.api.dto.SettlementRequest;
import com.payflow.merchant.api.dto.SettlementResponse;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantStatus;
import com.payflow.merchant.domain.SettlementPayout;
import com.payflow.merchant.domain.SettlementStatus;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.integration.MerchantWalletClient.AccountSnapshot;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingPayload;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingResponse;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.repository.SettlementPayoutRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orchestrates merchant settlement payout requests (moving funds from the merchant wallet to
 * {@code SYSTEM_SETTLEMENT}) and Admin approval/paid/rejection workflows (posting a compensating
 * {@code REVERSAL} journal back to the merchant wallet on rejection).
 */
@Service
public class SettlementService {

    private static final String SYSTEM_SETTLEMENT = "SYSTEM_SETTLEMENT";
    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final int MAX_SCALE = 2;
    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    private final MerchantRepository merchantRepository;
    private final SettlementPayoutRepository settlementRepository;
    private final MerchantWalletClient walletClient;
    private final TransactionTemplate transactionTemplate;

    public SettlementService(
            MerchantRepository merchantRepository,
            SettlementPayoutRepository settlementRepository,
            MerchantWalletClient walletClient,
            PlatformTransactionManager transactionManager
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository, "merchantRepository must not be null");
        this.settlementRepository = Objects.requireNonNull(settlementRepository, "settlementRepository must not be null");
        this.walletClient = Objects.requireNonNull(walletClient, "walletClient must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    /**
     * Submits a settlement payout request, debiting the merchant wallet into
     * {@code SYSTEM_SETTLEMENT} via a deterministic idempotent {@code SETTLEMENT} journal.
     */
    public SettlementResponse requestSettlement(
            UUID ownerUserId,
            String rawIdempotencyKey,
            SettlementRequest request
    ) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        if (rawIdempotencyKey == null || rawIdempotencyKey.isBlank()) {
            throw new PayFlowException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Missing Idempotency-Key",
                    "Header 'Idempotency-Key' is required."
            ) {
            };
        }
        String key = rawIdempotencyKey.trim();
        BigDecimal scaleAmount = validateAndNormalizeAmount(request.amount());
        BigDecimal ledgerAmount = MoneyUtils.normalize(scaleAmount);
        String currency = Merchant.normalizeCurrency(request.currency());

        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));
        if (merchant.getStatus() != MerchantStatus.ACTIVE) {
            throw new BusinessRuleException(
                    "MERCHANT_NOT_ACTIVE",
                    "Merchant Not Active",
                    "Merchant must be ACTIVE to request settlements."
            );
        }
        if (merchant.getWalletAccountId() == null) {
            throw new BusinessRuleException(
                    "MERCHANT_WALLET_NOT_PROVISIONED",
                    "Merchant Wallet Unavailable",
                    "Merchant wallet has not been provisioned yet."
            );
        }

        AccountSnapshot wallet = walletClient.getAccount(merchant.getWalletAccountId());
        if (!ACTIVE_STATUS.equals(wallet.status())) {
            throw new BusinessRuleException(
                    "ACCOUNT_NOT_ACTIVE",
                    "Account Not Active",
                    "Merchant wallet must be ACTIVE to request settlements (status: " + wallet.status() + ")."
            );
        }
        if (!currency.equals(wallet.currency())) {
            throw new BusinessRuleException(
                    "CURRENCY_MISMATCH",
                    "Currency Mismatch",
                    "Settlement currency " + currency + " does not match wallet currency " + wallet.currency() + "."
            );
        }
        if (wallet.balance() == null || wallet.balance().compareTo(ledgerAmount) < 0) {
            throw new BusinessRuleException(
                    "INSUFFICIENT_FUNDS",
                    "Insufficient Funds",
                    "Requested payout exceeds available merchant wallet balance."
            );
        }

        AccountSnapshot settlementAccount = walletClient.getSystemAccount(SYSTEM_SETTLEMENT, currency);
        String referenceCode = "STL-" + HashUtils.sha256Hex(merchant.getId() + ":" + key)
                .substring(0, 24).toUpperCase(Locale.ROOT);

        JournalPostingPayload payload = new JournalPostingPayload(
                referenceCode,
                "SETTLEMENT",
                currency,
                "Merchant settlement payout request",
                null,
                ownerUserId,
                List.of(
                        new JournalPostingPayload.Leg(wallet.id(), "DEBIT", ledgerAmount),
                        new JournalPostingPayload.Leg(settlementAccount.id(), "CREDIT", ledgerAmount)
                )
        );
        JournalPostingResponse journal = walletClient.postJournal(payload);

        SettlementPayout saved = Objects.requireNonNull(transactionTemplate.execute(status -> {
            SettlementPayout payout = new SettlementPayout(
                    merchant.getId(), wallet.id(), ledgerAmount, currency, request.bankReference());
            payout.attachJournalId(journal.journalId());
            return settlementRepository.saveAndFlush(payout);
        }));

        log.info("Settlement payout requested [settlementId={}, merchantId={}, journalId={}, currency={}]",
                saved.getId(), merchant.getId(), journal.journalId(), currency);
        return SettlementResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<SettlementResponse> listMySettlements(UUID ownerUserId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId must not be null");
        Merchant merchant = merchantRepository.findByOwnerUserId(ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "No merchant profile found for the current user."
                ));
        return settlementRepository.findAllByMerchantIdOrderByCreatedAtDescIdDesc(merchant.getId()).stream()
                .map(SettlementResponse::from)
                .toList();
    }

    /**
     * Records an Admin decision ({@code APPROVED}, {@code PAID}, or {@code REJECTED}).
     * Rejecting a payout posts a balanced compensating {@code REVERSAL} journal restoring funds
     * from {@code SYSTEM_SETTLEMENT} back to the merchant wallet outside any DB lock.
     */
    public SettlementResponse decideSettlement(
            UUID settlementId,
            UUID adminUserId,
            SettlementDecisionRequest request
    ) {
        Objects.requireNonNull(settlementId, "settlementId must not be null");
        Objects.requireNonNull(adminUserId, "adminUserId must not be null");
        Objects.requireNonNull(request, "request must not be null");

        SettlementStatus decision = request.decision();
        if (decision == SettlementStatus.REQUESTED) {
            throw new BusinessRuleException(
                    "INVALID_SETTLEMENT_DECISION",
                    "Invalid Settlement Decision",
                    "Decision must be APPROVED, PAID, or REJECTED."
            );
        }

        if (decision == SettlementStatus.REJECTED) {
            return rejectAndReverse(settlementId, adminUserId);
        }

        SettlementPayout updated = Objects.requireNonNull(transactionTemplate.execute(status -> {
            SettlementPayout payout = settlementRepository.findByIdForUpdate(settlementId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "SETTLEMENT_NOT_FOUND",
                            "Settlement payout " + settlementId + " was not found."
                    ));
            if (decision == SettlementStatus.APPROVED) {
                payout.approve(adminUserId);
            } else {
                String effectiveRef = (request.bankReference() != null && !request.bankReference().isBlank())
                        ? request.bankReference()
                        : payout.getBankReference();
                if (effectiveRef == null || effectiveRef.isBlank()) {
                    throw new BusinessRuleException(
                            "BANK_REFERENCE_REQUIRED",
                            "Bank Reference Required",
                            "A bank reference is required to mark a settlement payout as PAID."
                    );
                }
                payout.markPaid(adminUserId, effectiveRef);
            }
            return settlementRepository.saveAndFlush(payout);
        }));

        log.info("Settlement payout updated [settlementId={}, adminUserId={}, status={}]",
                updated.getId(), adminUserId, updated.getStatus());
        return SettlementResponse.from(updated);
    }

    private SettlementResponse rejectAndReverse(UUID settlementId, UUID adminUserId) {
        ReversalTarget target = Objects.requireNonNull(transactionTemplate.execute(status -> {
            SettlementPayout payout = settlementRepository.findByIdForUpdate(settlementId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "SETTLEMENT_NOT_FOUND",
                            "Settlement payout " + settlementId + " was not found."
                    ));
            if (!payout.canReject()) {
                throw new InvalidStateTransitionException(
                        "INVALID_SETTLEMENT_STATUS_TRANSITION",
                        "Invalid Settlement Status Transition",
                        "Cannot transition settlement payout from " + payout.getStatus() + " to REJECTED."
                );
            }
            if (payout.getPaymentId() == null) {
                throw new BusinessRuleException(
                        "SETTLEMENT_JOURNAL_MISSING",
                        "Settlement Journal Missing",
                        "Settlement payout has no posted journal to reverse."
                );
            }
            return new ReversalTarget(
                    payout.getId(),
                    payout.getPaymentId(),
                    payout.getSourceAccountId(),
                    payout.getAmount(),
                    payout.getCurrency()
            );
        }));

        // Post compensating reversal outside DB lock using deterministic reference code.
        AccountSnapshot settlementAccount = walletClient.getSystemAccount(SYSTEM_SETTLEMENT, target.currency());
        String reversalRef = "STL-REV-" + target.settlementId().toString()
                .replace("-", "").toUpperCase(Locale.ROOT);
        walletClient.postJournal(new JournalPostingPayload(
                reversalRef,
                "REVERSAL",
                target.currency(),
                "Reversal for rejected settlement payout " + target.settlementId(),
                target.originalJournalId(),
                adminUserId,
                List.of(
                        new JournalPostingPayload.Leg(settlementAccount.id(), "DEBIT", target.amount()),
                        new JournalPostingPayload.Leg(target.merchantWalletId(), "CREDIT", target.amount())
                )
        ));

        SettlementPayout rejected = Objects.requireNonNull(transactionTemplate.execute(status -> {
            SettlementPayout payout = settlementRepository.findByIdForUpdate(settlementId).orElseThrow();
            payout.reject(adminUserId);
            return settlementRepository.saveAndFlush(payout);
        }));

        log.info("Settlement payout rejected and reversed [settlementId={}, adminUserId={}, originalJournalId={}]",
                rejected.getId(), adminUserId, target.originalJournalId());
        return SettlementResponse.from(rejected);
    }

    private static BigDecimal validateAndNormalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Amount is required.");
        }
        if (amount.scale() > MAX_SCALE) {
            throw new BusinessRuleException(
                    "INVALID_AMOUNT_SCALE",
                    "Invalid Amount Scale",
                    "Settlement amount must have at most " + MAX_SCALE + " decimal places."
            );
        }
        if (amount.signum() <= 0) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Settlement amount must be greater than zero.");
        }
        return amount.setScale(MAX_SCALE, RoundingMode.UNNECESSARY);
    }

    private record ReversalTarget(
            UUID settlementId,
            UUID originalJournalId,
            UUID merchantWalletId,
            BigDecimal amount,
            String currency
    ) {
    }
}

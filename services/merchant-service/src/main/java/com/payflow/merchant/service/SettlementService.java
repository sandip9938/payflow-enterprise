package com.payflow.merchant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ConflictException;
import com.payflow.common.exception.InvalidStateTransitionException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.util.HashUtils;
import com.payflow.common.util.MoneyUtils;
import com.payflow.common.web.PagedResponse;
import com.payflow.merchant.api.dto.SettlementDecisionRequest;
import com.payflow.merchant.api.dto.SettlementRequest;
import com.payflow.merchant.api.dto.SettlementResponse;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantStatus;
import com.payflow.merchant.domain.SettlementPayout;
import com.payflow.merchant.domain.SettlementStatus;
import com.payflow.merchant.integration.MerchantAuditClient;
import com.payflow.merchant.integration.MerchantWalletClient;
import com.payflow.merchant.integration.MerchantWalletClient.AccountSnapshot;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingPayload;
import com.payflow.merchant.integration.MerchantWalletClient.JournalPostingResponse;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.repository.SettlementPayoutRepository;
import com.payflow.outbox.service.OutboxService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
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
    private static final String REF_CODE_UNIQUE_INDEX = "uk_settlement_payouts_reference_code";
    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]{8,128}$");
    private static final int MAX_SCALE = 2;
    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    private final MerchantRepository merchantRepository;
    private final SettlementPayoutRepository settlementRepository;
    private final MerchantWalletClient walletClient;
    private final OutboxService outboxService;
    private final MerchantAuditClient auditClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate readTemplate;

    public SettlementService(
            MerchantRepository merchantRepository,
            SettlementPayoutRepository settlementRepository,
            MerchantWalletClient walletClient,
            OutboxService outboxService,
            MerchantAuditClient auditClient,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository, "merchantRepository must not be null");
        this.settlementRepository = Objects.requireNonNull(settlementRepository, "settlementRepository must not be null");
        this.walletClient = Objects.requireNonNull(walletClient, "walletClient must not be null");
        this.outboxService = Objects.requireNonNull(outboxService, "outboxService must not be null");
        this.auditClient = Objects.requireNonNull(auditClient, "auditClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        Objects.requireNonNull(transactionManager, "transactionManager must not be null");

        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.readTemplate = new TransactionTemplate(transactionManager);
        this.readTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readTemplate.setReadOnly(true);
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

        String key = validateIdempotencyKey(rawIdempotencyKey);
        BigDecimal scaleAmount = validateAndNormalizeAmount(request.amount());
        BigDecimal ledgerAmount = MoneyUtils.normalize(scaleAmount);
        String currency = Merchant.normalizeCurrency(request.currency());
        String normalizedBankRef = (request.bankReference() == null || request.bankReference().isBlank())
                ? null
                : request.bankReference().trim();

        SettlementRequest canonical = new SettlementRequest(scaleAmount, currency, normalizedBankRef);
        String requestHash = HashUtils.canonicalJsonSha256(canonical, objectMapper);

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

        String referenceCode = "STL-" + HashUtils.sha256Hex(merchant.getId() + ":" + key)
                .substring(0, 24).toUpperCase(Locale.ROOT);

        // Idempotent replay / hash-mismatch check before any downstream wallet call.
        Optional<SettlementPayout> existingOpt = settlementRepository.findByReferenceCode(referenceCode);
        if (existingOpt.isPresent()) {
            return replayOrRejectMismatch(existingOpt.get(), requestHash);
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

        try {
            SettlementPayout saved = Objects.requireNonNull(transactionTemplate.execute(status -> {
                SettlementPayout payout = new SettlementPayout(
                        merchant.getId(), wallet.id(), ledgerAmount, currency, normalizedBankRef);
                payout.attachJournalId(journal.journalId());
                payout.attachIdempotencyMetadata(referenceCode, requestHash);
                SettlementPayout persisted = settlementRepository.saveAndFlush(payout);
                outboxService.enqueue("SETTLEMENT", persisted.getId(), "SETTLEMENT_REQUESTED",
                        settlementEventPayload(persisted));
                return persisted;
            }));

            log.info("Settlement payout requested [settlementId={}, merchantId={}, journalId={}, currency={}]",
                    saved.getId(), merchant.getId(), journal.journalId(), currency);
            return SettlementResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            if (!isReferenceCodeUniqueViolation(ex)) {
                throw ex;
            }
            SettlementPayout winner = Objects.requireNonNull(
                            readTemplate.execute(status -> settlementRepository.findByReferenceCode(referenceCode)))
                    .orElseThrow(() -> ex);
            return replayOrRejectMismatch(winner, requestHash);
        }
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
     * Rejecting a payout marks {@code reversal_pending = true} under lock before posting a
     * compensating {@code REVERSAL} journal outside the DB lock, blocking concurrent
     * {@code APPROVED}/{@code PAID} decisions and recovering idempotently if a retry encounters
     * {@code DUPLICATE_JOURNAL_REFERENCE}.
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
            SettlementPayout persisted = settlementRepository.saveAndFlush(payout);
            String eventType = decision == SettlementStatus.APPROVED ? "SETTLEMENT_APPROVED" : "SETTLEMENT_PAID";
            outboxService.enqueue("SETTLEMENT", persisted.getId(), eventType, settlementEventPayload(persisted));
            return persisted;
        }));

        auditClient.record(
                adminUserId,
                "ROLE_ADMIN",
                "SETTLEMENT_DECISION_RECORDED",
                "SETTLEMENT_PAYOUT",
                updated.getId(),
                settlementEventPayload(updated)
        );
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
            if (!payout.isReversalPending()) {
                payout.markReversalPending();
                settlementRepository.saveAndFlush(payout);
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
        try {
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
        } catch (ConflictException ex) {
            if (!"DUPLICATE_JOURNAL_REFERENCE".equals(ex.getErrorCode())) {
                throw ex;
            }
            log.info("Compensating reversal journal already committed; completing REJECTED transition [settlementId={}, reversalRef={}]",
                    target.settlementId(), reversalRef);
        }

        SettlementPayout rejected = Objects.requireNonNull(transactionTemplate.execute(status -> {
            SettlementPayout payout = settlementRepository.findByIdForUpdate(settlementId).orElseThrow();
            payout.reject(adminUserId);
            SettlementPayout persisted = settlementRepository.saveAndFlush(payout);
            outboxService.enqueue("SETTLEMENT", persisted.getId(), "SETTLEMENT_REJECTED",
                    settlementEventPayload(persisted));
            return persisted;
        }));

        auditClient.record(
                adminUserId,
                "ROLE_ADMIN",
                "SETTLEMENT_DECISION_RECORDED",
                "SETTLEMENT_PAYOUT",
                rejected.getId(),
                settlementEventPayload(rejected)
        );
        log.info("Settlement payout rejected and reversed [settlementId={}, adminUserId={}, originalJournalId={}]",
                rejected.getId(), adminUserId, target.originalJournalId());
        return SettlementResponse.from(rejected);
    }

    private static SettlementResponse replayOrRejectMismatch(SettlementPayout existing, String requestHash) {
        if (existing.getRequestHash() != null && !existing.getRequestHash().equals(requestHash)) {
            throw new ConflictException(
                    "IDEMPOTENCY_KEY_REUSED",
                    "Idempotency Key Reused",
                    "The Idempotency-Key was already used with a different settlement request."
            );
        }
        return SettlementResponse.from(existing);
    }

    private static String validateIdempotencyKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new PayFlowException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Missing Idempotency-Key",
                    "Header 'Idempotency-Key' is required."
            ) {
            };
        }
        String trimmed = rawKey.trim();
        if (!IDEMPOTENCY_KEY_PATTERN.matcher(trimmed).matches()) {
            throw new PayFlowException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Invalid Idempotency-Key",
                    "Header 'Idempotency-Key' must be 8-128 characters using [A-Za-z0-9._:-]."
            ) {
            };
        }
        return trimmed;
    }

    private static boolean isReferenceCodeUniqueViolation(DataIntegrityViolationException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(REF_CODE_UNIQUE_INDEX)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    /**
     * Lists settlement payout requests for Admin/Auditor review, optionally filtered by status.
     */
    @Transactional(readOnly = true)
    public PagedResponse<SettlementResponse> listSettlementsForAdmin(SettlementStatus status, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Page<SettlementPayout> result = settlementRepository.findByOptionalStatus(
                status, PageRequest.of(safePage, safeSize));
        return PagedResponse.from(result.map(SettlementResponse::from));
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

    private static Map<String, Object> settlementEventPayload(SettlementPayout payout) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("settlementId", payout.getId());
        payload.put("merchantId", payout.getMerchantId());
        payload.put("sourceAccountId", payout.getSourceAccountId());
        payload.put("journalId", payout.getPaymentId());
        payload.put("amount", payout.getAmount());
        payload.put("currency", payout.getCurrency());
        payload.put("status", payout.getStatus().name());
        if (payout.getBankReference() != null) {
            payload.put("bankReference", payout.getBankReference());
        }
        return payload;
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

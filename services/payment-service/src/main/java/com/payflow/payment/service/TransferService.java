package com.payflow.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.util.HashUtils;
import com.payflow.common.util.MoneyUtils;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.outbox.service.OutboxService;
import com.payflow.payment.api.dto.TransferRequest;
import com.payflow.payment.api.dto.TransferResponse;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.KycLimitsClient;
import com.payflow.payment.integration.KycLimitsClient.KycLimitsSnapshot;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.security.RoleName;
import com.payflow.risk.service.RiskEvaluationService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orchestrates idempotent P2P wallet transfers with configurable fee routing across
 * {@code identity-kyc-service} (KYC limits) and {@code wallet-ledger-service} (account checks
 * and balanced 2-leg or 3-leg double-entry posting) without holding local DB locks across HTTP calls.
 */
@Service
public class TransferService {

    public static final String TRANSFER_ENDPOINT = "POST /api/v1/transfers";
    private static final String TRANSFER_INSTANCE_PATH = "/api/v1/transfers";
    private static final String ERROR_TYPE_PREFIX = "https://api.payflow.dev/errors/";
    private static final String UNKNOWN_CORRELATION_ID = "unknown";
    private static final int MAX_TRANSFER_SCALE = 2;
    private static final String SYSTEM_FEE_REVENUE = "SYSTEM_FEE_REVENUE";
    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final Logger log = LoggerFactory.getLogger(TransferService.class);

    private final PaymentRepository paymentRepository;
    private final IdempotencyService idempotencyService;
    private final FeePolicyService feePolicyService;
    private final WalletLedgerClient walletLedgerClient;
    private final KycLimitsClient kycLimitsClient;
    private final RiskEvaluationService riskEvaluationService;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public TransferService(
            PaymentRepository paymentRepository,
            IdempotencyService idempotencyService,
            FeePolicyService feePolicyService,
            WalletLedgerClient walletLedgerClient,
            KycLimitsClient kycLimitsClient,
            RiskEvaluationService riskEvaluationService,
            OutboxService outboxService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.paymentRepository = Objects.requireNonNull(paymentRepository, "paymentRepository must not be null");
        this.idempotencyService = Objects.requireNonNull(idempotencyService, "idempotencyService must not be null");
        this.feePolicyService = Objects.requireNonNull(feePolicyService, "feePolicyService must not be null");
        this.walletLedgerClient = Objects.requireNonNull(walletLedgerClient, "walletLedgerClient must not be null");
        this.kycLimitsClient = Objects.requireNonNull(kycLimitsClient, "kycLimitsClient must not be null");
        this.riskEvaluationService = Objects.requireNonNull(
                riskEvaluationService, "riskEvaluationService must not be null");
        this.outboxService = Objects.requireNonNull(outboxService, "outboxService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    /**
     * Executes an idempotent P2P wallet transfer. Posts a 2-leg journal when fee is zero, or a
     * balanced 3-leg journal ({@code DEBIT source (amount + fee)}, {@code CREDIT destination (amount)},
     * {@code CREDIT SYSTEM_FEE_REVENUE (fee)}) when fee is positive.
     */
    public PaymentHttpResult transfer(
            UUID callerUserId,
            Set<RoleName> callerRoles,
            String rawIdempotencyKey,
            TransferRequest request
    ) {
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String validatedKey = idempotencyService.validateKey(rawIdempotencyKey);
        BigDecimal transferScaleAmount = validateAndNormalizeAmount(request.amount());
        BigDecimal ledgerAmount = MoneyUtils.normalize(transferScaleAmount);
        String currency = Payment.normalizeCurrency(request.currency());
        String description = normalizeDescription(request.description());

        TransferRequest canonicalRequest = new TransferRequest(
                request.sourceAccountId(),
                request.destinationAccountId(),
                transferScaleAmount,
                currency,
                description
        );
        String requestHash = HashUtils.canonicalJsonSha256(canonicalRequest, objectMapper);

        IdempotencyAcquireResult acquireResult =
                idempotencyService.acquire(callerUserId, validatedKey, TRANSFER_ENDPOINT, requestHash);
        if (acquireResult instanceof IdempotencyAcquireResult.Replay replay) {
            return new PaymentHttpResult(replay.responseStatus(), replay.responseBody());
        }

        UUID recordId = ((IdempotencyAcquireResult.Acquired) acquireResult).recordId();
        UUID paymentId = null;
        boolean postingAttempted = false;
        try {
            if (request.sourceAccountId().equals(request.destinationAccountId())) {
                throw new BusinessRuleException(
                        "SELF_TRANSFER_NOT_ALLOWED",
                        "Self Transfer Not Allowed",
                        "Source and destination accounts must be different."
                );
            }

            AccountSnapshot source = walletLedgerClient.getAccount(request.sourceAccountId());
            if (!callerUserId.equals(source.ownerUserId())) {
                throw new ForbiddenOperationException(
                        "ACCOUNT_ACCESS_DENIED",
                        "You do not have permission to transfer from this account."
                );
            }
            if (isSystemAccount(source)) {
                throw new BusinessRuleException(
                        "SYSTEM_ACCOUNT_TRANSFER_NOT_ALLOWED",
                        "Invalid Source Account",
                        "P2P transfers cannot use platform system accounts."
                );
            }
            if (!ACTIVE_STATUS.equals(source.status())) {
                throw new BusinessRuleException(
                        "ACCOUNT_NOT_ACTIVE",
                        "Account Not Active",
                        "Source wallet must be ACTIVE to send transfers (status: " + source.status() + ")."
                );
            }

            AccountSnapshot destination = walletLedgerClient.getAccount(request.destinationAccountId());
            if (isSystemAccount(destination)) {
                throw new BusinessRuleException(
                        "SYSTEM_ACCOUNT_TRANSFER_NOT_ALLOWED",
                        "Invalid Destination Account",
                        "P2P transfers cannot target platform system accounts."
                );
            }
            if (!ACTIVE_STATUS.equals(destination.status())) {
                throw new BusinessRuleException(
                        "ACCOUNT_NOT_ACTIVE",
                        "Account Not Active",
                        "Destination wallet must be ACTIVE to receive transfers (status: " + destination.status() + ")."
                );
            }

            if (!currency.equals(source.currency()) || !currency.equals(destination.currency())) {
                throw new BusinessRuleException(
                        "CURRENCY_MISMATCH",
                        "Currency Mismatch",
                        "Transfer currency must match both source and destination wallet currencies."
                );
            }

            UUID kycSubjectUserId = source.ownerUserId() != null ? source.ownerUserId() : callerUserId;
            KycLimitsSnapshot limits = kycLimitsClient.getLimits(kycSubjectUserId);
            if (limits.maxSingleTransaction() == null
                    || ledgerAmount.compareTo(limits.maxSingleTransaction()) > 0) {
                throw new BusinessRuleException(
                        "KYC_LIMIT_EXCEEDED",
                        "KYC Transaction Limit Exceeded",
                        "Transfer amount exceeds your current KYC tier single-transaction limit."
                );
            }

            riskEvaluationService.evaluatePreTransfer(
                    kycSubjectUserId, source.id(), ledgerAmount, currency, limits);

            BigDecimal ledgerFee = feePolicyService.calculateP2pFee(transferScaleAmount);
            BigDecimal totalDebit = MoneyUtils.normalize(ledgerAmount.add(ledgerFee));

            if (source.balance() != null && source.balance().compareTo(totalDebit) < 0) {
                throw new BusinessRuleException(
                        "INSUFFICIENT_FUNDS",
                        "Insufficient Funds",
                        "Source wallet balance is insufficient to cover the transfer amount and fee."
                );
            }

            AccountSnapshot feeRevenueAccount = ledgerFee.signum() > 0
                    ? walletLedgerClient.getSystemAccount(SYSTEM_FEE_REVENUE, currency)
                    : null;

            String externalRef = "PAY-TRF-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();

            Payment processingPayment = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment payment = new Payment(
                        externalRef,
                        PaymentType.P2P_TRANSFER,
                        source.id(),
                        destination.id(),
                        null,
                        null,
                        ledgerAmount,
                        ledgerFee,
                        currency,
                        callerUserId,
                        null
                );
                payment.markPending();
                payment.markProcessing();
                return paymentRepository.saveAndFlush(payment);
            }));
            paymentId = processingPayment.getId();

            List<JournalPostingPayload.Leg> legs = new ArrayList<>(3);
            legs.add(new JournalPostingPayload.Leg(source.id(), "DEBIT", totalDebit));
            legs.add(new JournalPostingPayload.Leg(destination.id(), "CREDIT", ledgerAmount));
            if (feeRevenueAccount != null) {
                legs.add(new JournalPostingPayload.Leg(feeRevenueAccount.id(), "CREDIT", ledgerFee));
            }

            JournalPostingPayload payload = new JournalPostingPayload(
                    externalRef,
                    "P2P_TRANSFER",
                    currency,
                    description != null ? description : "P2P wallet transfer",
                    null,
                    callerUserId,
                    legs
            );

            postingAttempted = true;
            JournalPostingResponse journal = walletLedgerClient.postJournal(payload);

            BigDecimal newSourceBalance = journal.entries().stream()
                    .filter(e -> source.id().equals(e.accountId()))
                    .map(JournalPostingResponse.Entry::balanceAfter)
                    .reduce((first, second) -> second)
                    .orElse(null);

            final UUID finalPaymentId = paymentId;
            String responseJson = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment payment = paymentRepository.findById(finalPaymentId).orElseThrow();
                payment.markSucceeded(journal.journalId());
                Payment saved = paymentRepository.saveAndFlush(payment);

                TransferResponse response = new TransferResponse(
                        saved.getId(),
                        saved.getExternalRef(),
                        saved.getPaymentType(),
                        saved.getSourceAccountId(),
                        saved.getDestinationAccountId(),
                        saved.getJournalId(),
                        saved.getAmount(),
                        saved.getFeeAmount(),
                        totalDebit,
                        saved.getCurrency(),
                        saved.getStatus(),
                        newSourceBalance,
                        saved.getCreatedAt()
                );
                String json = serializeJson(response);
                outboxService.enqueue("PAYMENT", saved.getId(), "TRANSFER_COMPLETED", response);
                idempotencyService.markCompleted(recordId, HttpStatus.CREATED.value(), json);
                return json;
            }));

            log.info("Transfer completed [paymentId={}, externalRef={}, journalId={}, sourceAccountId={}, destinationAccountId={}, currency={}]",
                    paymentId, externalRef, journal.journalId(), source.id(), destination.id(), currency);
            return new PaymentHttpResult(HttpStatus.CREATED.value(), responseJson);
        } catch (PayFlowException ex) {
            if (ex.getStatus().is5xxServerError()) {
                if (postingAttempted) {
                    log.error("Ambiguous downstream failure during transfer posting; leaving payment PROCESSING and key IN_PROGRESS [paymentId={}, recordId={}, errorCode={}, status={}]",
                            paymentId, recordId, ex.getErrorCode(), ex.getStatus().value());
                } else {
                    idempotencyService.markFailed(recordId, null, null);
                }
                throw ex;
            }
            recordFailure(paymentId, recordId, ex);
            throw ex;
        }
    }

    private void recordFailure(UUID paymentId, UUID recordId, PayFlowException ex) {
        if (paymentId != null) {
            transactionTemplate.executeWithoutResult(status ->
                    paymentRepository.findById(paymentId).ifPresent(payment -> {
                        if (!payment.getStatus().isTerminal()) {
                            payment.markFailed(ex.getErrorCode() + ": " + ex.getMessage());
                            paymentRepository.saveAndFlush(payment);
                        }
                    }));
        }
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UNKNOWN_CORRELATION_ID;
        }
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", ERROR_TYPE_PREFIX + ex.getErrorCode().toLowerCase(Locale.ROOT).replace('_', '-'));
        problem.put("title", ex.getTitle());
        problem.put("status", ex.getStatus().value());
        problem.put("detail", ex.getMessage());
        problem.put("instance", TRANSFER_INSTANCE_PATH);
        problem.put("errorCode", ex.getErrorCode());
        problem.put("correlationId", correlationId);
        problem.put("timestamp", Instant.now().toString());
        idempotencyService.markFailed(recordId, ex.getStatus().value(), serializeJson(problem));
    }

    private static boolean isSystemAccount(AccountSnapshot account) {
        return account.accountType() != null && account.accountType().startsWith("SYSTEM_");
    }

    private static BigDecimal validateAndNormalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Amount is required.");
        }
        if (amount.scale() > MAX_TRANSFER_SCALE) {
            throw new BusinessRuleException(
                    "INVALID_AMOUNT_SCALE",
                    "Invalid Amount Scale",
                    "Transfer amount must have at most " + MAX_TRANSFER_SCALE + " decimal places."
            );
        }
        if (amount.signum() <= 0) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Transfer amount must be greater than zero.");
        }
        return amount.setScale(MAX_TRANSFER_SCALE, RoundingMode.UNNECESSARY);
    }

    private static String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.length() > TransferRequest.MAX_DESCRIPTION_LENGTH) {
            throw new BusinessRuleException(
                    "INVALID_DESCRIPTION",
                    "Description must not exceed " + TransferRequest.MAX_DESCRIPTION_LENGTH + " characters."
            );
        }
        return trimmed;
    }

    private String serializeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON payload", ex);
        }
    }
}

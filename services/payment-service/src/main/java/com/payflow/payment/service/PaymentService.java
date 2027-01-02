package com.payflow.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.util.HashUtils;
import com.payflow.common.util.MoneyUtils;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.payment.api.dto.DepositRequest;
import com.payflow.payment.api.dto.DepositResponse;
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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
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
 * Orchestrates idempotent wallet deposits across {@code identity-kyc-service} (KYC tier limits)
 * and {@code wallet-ledger-service} (account validation and atomic double-entry posting) without
 * holding local database locks across outbound HTTP calls.
 */
@Service
public class PaymentService {

    public static final String DEPOSIT_ENDPOINT = "POST /api/v1/payments/deposits";
    private static final String DEPOSIT_INSTANCE_PATH = "/api/v1/payments/deposits";
    private static final String ERROR_TYPE_PREFIX = "https://api.payflow.dev/errors/";
    private static final String UNKNOWN_CORRELATION_ID = "unknown";
    private static final int MAX_DEPOSIT_SCALE = 2;
    private static final String SYSTEM_CLEARING = "SYSTEM_CLEARING";
    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository paymentRepository;
    private final IdempotencyService idempotencyService;
    private final WalletLedgerClient walletLedgerClient;
    private final KycLimitsClient kycLimitsClient;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public PaymentService(
            PaymentRepository paymentRepository,
            IdempotencyService idempotencyService,
            WalletLedgerClient walletLedgerClient,
            KycLimitsClient kycLimitsClient,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.paymentRepository = Objects.requireNonNull(paymentRepository, "paymentRepository must not be null");
        this.idempotencyService = Objects.requireNonNull(idempotencyService, "idempotencyService must not be null");
        this.walletLedgerClient = Objects.requireNonNull(walletLedgerClient, "walletLedgerClient must not be null");
        this.kycLimitsClient = Objects.requireNonNull(kycLimitsClient, "kycLimitsClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    /**
     * Executes an idempotent simulated wallet deposit from {@code SYSTEM_CLEARING} into the
     * target wallet account, obeying ownership, status, currency, scale, and KYC single-deposit
     * limit checks.
     */
    public PaymentHttpResult deposit(
            UUID callerUserId,
            Set<RoleName> callerRoles,
            String rawIdempotencyKey,
            DepositRequest request
    ) {
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String validatedKey = idempotencyService.validateKey(rawIdempotencyKey);
        BigDecimal depositScaleAmount = validateAndNormalizeDepositAmount(request.amount());
        BigDecimal ledgerAmount = MoneyUtils.normalize(depositScaleAmount);
        String currency = Payment.normalizeCurrency(request.currency());
        String description = normalizeDescription(request.description());

        DepositRequest canonicalRequest = new DepositRequest(
                request.accountId(), depositScaleAmount, currency, description);
        String requestHash = HashUtils.canonicalJsonSha256(canonicalRequest, objectMapper);

        IdempotencyAcquireResult acquireResult =
                idempotencyService.acquire(callerUserId, validatedKey, DEPOSIT_ENDPOINT, requestHash);
        if (acquireResult instanceof IdempotencyAcquireResult.Replay replay) {
            return new PaymentHttpResult(replay.responseStatus(), replay.responseBody());
        }

        UUID recordId = ((IdempotencyAcquireResult.Acquired) acquireResult).recordId();
        UUID paymentId = null;
        boolean postingAttempted = false;
        try {
            AccountSnapshot target = walletLedgerClient.getAccount(request.accountId());
            if (!callerRoles.contains(RoleName.ROLE_ADMIN) && !callerUserId.equals(target.ownerUserId())) {
                throw new ForbiddenOperationException(
                        "ACCOUNT_ACCESS_DENIED",
                        "You do not have permission to deposit into this account."
                );
            }
            if (target.accountType() != null && target.accountType().startsWith("SYSTEM_")) {
                throw new BusinessRuleException(
                        "SYSTEM_ACCOUNT_DEPOSIT_NOT_ALLOWED",
                        "Invalid Target Account",
                        "Deposits cannot target platform system accounts."
                );
            }
            if (!ACTIVE_STATUS.equals(target.status())) {
                throw new BusinessRuleException(
                        "ACCOUNT_NOT_ACTIVE",
                        "Account Not Active",
                        "Target wallet must be ACTIVE to accept deposits (status: " + target.status() + ")."
                );
            }
            if (!currency.equals(target.currency())) {
                throw new BusinessRuleException(
                        "CURRENCY_MISMATCH",
                        "Currency Mismatch",
                        "Deposit currency " + currency + " does not match wallet currency " + target.currency() + "."
                );
            }

            UUID kycSubjectUserId = target.ownerUserId() != null ? target.ownerUserId() : callerUserId;
            KycLimitsSnapshot limits = kycLimitsClient.getLimits(kycSubjectUserId);
            if (limits.maxSingleDeposit() == null
                    || ledgerAmount.compareTo(limits.maxSingleDeposit()) > 0) {
                throw new BusinessRuleException(
                        "KYC_LIMIT_EXCEEDED",
                        "KYC Deposit Limit Exceeded",
                        "Deposit amount exceeds your current KYC tier single-deposit limit."
                );
            }

            AccountSnapshot clearing = walletLedgerClient.getSystemAccount(SYSTEM_CLEARING, currency);
            String externalRef = "PAY-DEP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();

            Payment processingPayment = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment payment = new Payment(
                        externalRef,
                        PaymentType.DEPOSIT,
                        clearing.id(),
                        target.id(),
                        null,
                        null,
                        ledgerAmount,
                        BigDecimal.ZERO,
                        currency,
                        callerUserId,
                        null
                );
                payment.markPending();
                payment.markProcessing();
                return paymentRepository.saveAndFlush(payment);
            }));
            paymentId = processingPayment.getId();

            JournalPostingPayload payload = new JournalPostingPayload(
                    externalRef,
                    "DEPOSIT",
                    currency,
                    description != null ? description : "Wallet deposit",
                    null,
                    callerUserId,
                    List.of(
                            new JournalPostingPayload.Leg(clearing.id(), "DEBIT", ledgerAmount),
                            new JournalPostingPayload.Leg(target.id(), "CREDIT", ledgerAmount)
                    )
            );
            postingAttempted = true;
            JournalPostingResponse journal = walletLedgerClient.postJournal(payload);

            BigDecimal newBalance = journal.entries().stream()
                    .filter(e -> target.id().equals(e.accountId()))
                    .map(JournalPostingResponse.Entry::balanceAfter)
                    .reduce((first, second) -> second)
                    .orElse(null);

            final UUID finalPaymentId = paymentId;
            String responseJson = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment payment = paymentRepository.findById(finalPaymentId).orElseThrow();
                payment.markSucceeded(journal.journalId());
                Payment saved = paymentRepository.saveAndFlush(payment);

                DepositResponse response = new DepositResponse(
                        saved.getId(),
                        saved.getExternalRef(),
                        saved.getPaymentType(),
                        saved.getSourceAccountId(),
                        saved.getDestinationAccountId(),
                        saved.getJournalId(),
                        saved.getAmount(),
                        saved.getFeeAmount(),
                        saved.getCurrency(),
                        saved.getStatus(),
                        newBalance,
                        saved.getCreatedAt()
                );
                String json = serializeJson(response);
                idempotencyService.markCompleted(recordId, HttpStatus.CREATED.value(), json);
                return json;
            }));

            log.info("Deposit completed [paymentId={}, externalRef={}, journalId={}, accountId={}, currency={}]",
                    paymentId, externalRef, journal.journalId(), target.id(), currency);
            return new PaymentHttpResult(HttpStatus.CREATED.value(), responseJson);
        } catch (PayFlowException ex) {
            if (ex.getStatus().is5xxServerError()) {
                if (postingAttempted) {
                    log.error("Ambiguous downstream failure during ledger posting; leaving payment PROCESSING and key IN_PROGRESS [paymentId={}, recordId={}, errorCode={}, status={}]",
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
        problem.put("instance", DEPOSIT_INSTANCE_PATH);
        problem.put("errorCode", ex.getErrorCode());
        problem.put("correlationId", correlationId);
        problem.put("timestamp", Instant.now().toString());
        String failureBody = serializeJson(problem);
        idempotencyService.markFailed(recordId, ex.getStatus().value(), failureBody);
    }

    private static BigDecimal validateAndNormalizeDepositAmount(BigDecimal amount) {
        if (amount == null) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Amount is required.");
        }
        if (amount.scale() > MAX_DEPOSIT_SCALE) {
            throw new BusinessRuleException(
                    "INVALID_AMOUNT_SCALE",
                    "Invalid Amount Scale",
                    "Deposit amount must have at most " + MAX_DEPOSIT_SCALE + " decimal places."
            );
        }
        if (amount.signum() <= 0) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Deposit amount must be greater than zero.");
        }
        return amount.setScale(MAX_DEPOSIT_SCALE, RoundingMode.UNNECESSARY);
    }

    private static String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.length() > DepositRequest.MAX_DESCRIPTION_LENGTH) {
            throw new BusinessRuleException(
                    "INVALID_DESCRIPTION",
                    "Description must not exceed " + DepositRequest.MAX_DESCRIPTION_LENGTH + " characters."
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

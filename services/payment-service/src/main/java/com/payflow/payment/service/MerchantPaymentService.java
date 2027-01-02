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
import com.payflow.payment.api.dto.MerchantPaymentCommandRequest;
import com.payflow.payment.api.dto.MerchantPaymentResponse;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingPayload;
import com.payflow.payment.integration.WalletLedgerClient.JournalPostingResponse;
import com.payflow.payment.repository.PaymentRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes idempotent merchant checkout payments with basis-point ({@code fee_bps}) fee routing.
 * Posts a balanced 3-leg journal ({@code DEBIT customer}, {@code CREDIT merchant (amount - fee)},
 * {@code CREDIT SYSTEM_FEE_REVENUE (fee)}) when fee is positive, or a 2-leg journal when fee is zero.
 */
@Service
public class MerchantPaymentService {

    public static final String MERCHANT_PAYMENT_ENDPOINT = "POST /api/v1/merchant-payments";
    private static final String MERCHANT_PAYMENT_INSTANCE_PATH = "/api/v1/merchant-payments";
    private static final String ERROR_TYPE_PREFIX = "https://api.payflow.dev/errors/";
    private static final String UNKNOWN_CORRELATION_ID = "unknown";
    private static final String SYSTEM_FEE_REVENUE = "SYSTEM_FEE_REVENUE";
    private static final String ACTIVE_STATUS = "ACTIVE";
    private static final String MERCHANT_ACCOUNT_TYPE = "MERCHANT";
    private static final int MAX_SCALE = 2;
    private static final int MAX_FEE_BPS = 10_000;
    private static final BigDecimal BPS_DENOMINATOR = BigDecimal.valueOf(10_000);
    private static final Logger log = LoggerFactory.getLogger(MerchantPaymentService.class);

    private final PaymentRepository paymentRepository;
    private final IdempotencyService idempotencyService;
    private final WalletLedgerClient walletLedgerClient;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public MerchantPaymentService(
            PaymentRepository paymentRepository,
            IdempotencyService idempotencyService,
            WalletLedgerClient walletLedgerClient,
            OutboxService outboxService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.paymentRepository = Objects.requireNonNull(paymentRepository, "paymentRepository must not be null");
        this.idempotencyService = Objects.requireNonNull(idempotencyService, "idempotencyService must not be null");
        this.walletLedgerClient = Objects.requireNonNull(walletLedgerClient, "walletLedgerClient must not be null");
        this.outboxService = Objects.requireNonNull(outboxService, "outboxService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.transactionTemplate = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    }

    /**
     * Computes exact basis-point fee using banker's rounding ({@link RoundingMode#HALF_EVEN}) to
     * 2 decimal places, normalized to ledger {@code NUMERIC(19, 4)} scale.
     */
    public static BigDecimal calculateBasisPointFee(BigDecimal amount, int feeBps) {
        Objects.requireNonNull(amount, "amount must not be null");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (feeBps < 0 || feeBps > MAX_FEE_BPS) {
            throw new IllegalArgumentException("feeBps must be between 0 and " + MAX_FEE_BPS);
        }
        if (feeBps == 0) {
            return MoneyUtils.normalize(BigDecimal.ZERO);
        }
        BigDecimal fee = amount
                .multiply(BigDecimal.valueOf(feeBps))
                .divide(BPS_DENOMINATOR, MAX_SCALE, RoundingMode.HALF_EVEN);
        return MoneyUtils.normalize(fee);
    }

    /**
     * Collects a customer wallet payment into the authenticated merchant's wallet net of
     * basis-point platform fees.
     */
    public PaymentHttpResult collect(String rawIdempotencyKey, MerchantPaymentCommandRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        String validatedKey = idempotencyService.validateKey(rawIdempotencyKey);
        BigDecimal scaleAmount = validateAndNormalizeAmount(request.amount());
        BigDecimal ledgerAmount = MoneyUtils.normalize(scaleAmount);
        String currency = Payment.normalizeCurrency(request.currency());
        String description = normalizeDescription(request.description());

        MerchantPaymentCommandRequest canonical = new MerchantPaymentCommandRequest(
                request.merchantId(),
                request.merchantOwnerUserId(),
                request.merchantWalletAccountId(),
                request.feeBps(),
                request.customerAccountId(),
                scaleAmount,
                currency,
                description
        );
        String requestHash = HashUtils.canonicalJsonSha256(canonical, objectMapper);

        IdempotencyAcquireResult acquireResult = idempotencyService.acquire(
                request.merchantId(), validatedKey, MERCHANT_PAYMENT_ENDPOINT, requestHash);
        if (acquireResult instanceof IdempotencyAcquireResult.Replay replay) {
            return new PaymentHttpResult(replay.responseStatus(), replay.responseBody());
        }

        UUID recordId = ((IdempotencyAcquireResult.Acquired) acquireResult).recordId();
        UUID paymentId = null;
        boolean postingAttempted = false;
        try {
            if (request.customerAccountId().equals(request.merchantWalletAccountId())) {
                throw new BusinessRuleException(
                        "SELF_TRANSFER_NOT_ALLOWED",
                        "Self Payment Not Allowed",
                        "Customer and merchant wallet accounts must be different."
                );
            }

            AccountSnapshot customer = walletLedgerClient.getAccount(request.customerAccountId());
            if (isSystemAccount(customer)) {
                throw new BusinessRuleException(
                        "SYSTEM_ACCOUNT_PAYMENT_NOT_ALLOWED",
                        "Invalid Customer Account",
                        "Merchant payments cannot debit platform system accounts."
                );
            }
            if (!ACTIVE_STATUS.equals(customer.status())) {
                throw new BusinessRuleException(
                        "ACCOUNT_NOT_ACTIVE",
                        "Account Not Active",
                        "Customer wallet must be ACTIVE (status: " + customer.status() + ")."
                );
            }

            AccountSnapshot merchantWallet = walletLedgerClient.getAccount(request.merchantWalletAccountId());
            if (!MERCHANT_ACCOUNT_TYPE.equals(merchantWallet.accountType())
                    || !request.merchantId().equals(merchantWallet.merchantId())) {
                throw new ForbiddenOperationException(
                        "MERCHANT_WALLET_MISMATCH",
                        "Destination account does not belong to the authenticated merchant."
                );
            }
            if (!ACTIVE_STATUS.equals(merchantWallet.status())) {
                throw new BusinessRuleException(
                        "ACCOUNT_NOT_ACTIVE",
                        "Account Not Active",
                        "Merchant wallet must be ACTIVE (status: " + merchantWallet.status() + ")."
                );
            }

            if (!currency.equals(customer.currency()) || !currency.equals(merchantWallet.currency())) {
                throw new BusinessRuleException(
                        "CURRENCY_MISMATCH",
                        "Currency Mismatch",
                        "Payment currency must match both customer and merchant wallet currencies."
                );
            }

            if (customer.balance() != null && customer.balance().compareTo(ledgerAmount) < 0) {
                throw new BusinessRuleException(
                        "INSUFFICIENT_FUNDS",
                        "Insufficient Funds",
                        "Customer wallet balance is insufficient for this payment."
                );
            }

            BigDecimal feeAmount = calculateBasisPointFee(scaleAmount, request.feeBps());
            BigDecimal netMerchantAmount = MoneyUtils.normalize(ledgerAmount.subtract(feeAmount));
            AccountSnapshot feeRevenueAccount = feeAmount.signum() > 0
                    ? walletLedgerClient.getSystemAccount(SYSTEM_FEE_REVENUE, currency)
                    : null;

            String externalRef = "PAY-MRC-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();

            Payment processingPayment = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment payment = new Payment(
                        externalRef,
                        PaymentType.MERCHANT_PAYMENT,
                        customer.id(),
                        merchantWallet.id(),
                        request.merchantId(),
                        null,
                        ledgerAmount,
                        feeAmount,
                        currency,
                        request.merchantOwnerUserId(),
                        null
                );
                payment.markPending();
                payment.markProcessing();
                return paymentRepository.saveAndFlush(payment);
            }));
            paymentId = processingPayment.getId();

            List<JournalPostingPayload.Leg> legs = new ArrayList<>(3);
            legs.add(new JournalPostingPayload.Leg(customer.id(), "DEBIT", ledgerAmount));
            if (netMerchantAmount.signum() > 0) {
                legs.add(new JournalPostingPayload.Leg(merchantWallet.id(), "CREDIT", netMerchantAmount));
            }
            if (feeRevenueAccount != null) {
                legs.add(new JournalPostingPayload.Leg(feeRevenueAccount.id(), "CREDIT", feeAmount));
            }

            JournalPostingPayload payload = new JournalPostingPayload(
                    externalRef,
                    "MERCHANT_PAYMENT",
                    currency,
                    description != null ? description : "Merchant checkout payment",
                    null,
                    request.merchantOwnerUserId(),
                    legs
            );

            postingAttempted = true;
            JournalPostingResponse journal = walletLedgerClient.postJournal(payload);

            final UUID finalPaymentId = paymentId;
            String responseJson = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment payment = paymentRepository.findById(finalPaymentId).orElseThrow();
                payment.markSucceeded(journal.journalId());
                Payment saved = paymentRepository.saveAndFlush(payment);

                MerchantPaymentResponse response = new MerchantPaymentResponse(
                        saved.getId(),
                        saved.getExternalRef(),
                        saved.getPaymentType(),
                        saved.getMerchantId(),
                        saved.getSourceAccountId(),
                        saved.getDestinationAccountId(),
                        saved.getJournalId(),
                        saved.getAmount(),
                        saved.getFeeAmount(),
                        netMerchantAmount,
                        saved.getCurrency(),
                        saved.getStatus(),
                        saved.getCreatedAt()
                );
                String json = serializeJson(response);
                outboxService.enqueue("PAYMENT", saved.getId(), "PAYMENT_SUCCEEDED", response);
                idempotencyService.markCompleted(recordId, HttpStatus.CREATED.value(), json);
                return json;
            }));

            log.info("Merchant payment completed [paymentId={}, externalRef={}, merchantId={}, journalId={}, currency={}]",
                    paymentId, externalRef, request.merchantId(), journal.journalId(), currency);
            return new PaymentHttpResult(HttpStatus.CREATED.value(), responseJson);
        } catch (PayFlowException ex) {
            if (ex.getStatus().is5xxServerError()) {
                if (postingAttempted) {
                    log.error("Ambiguous downstream failure during merchant payment posting; leaving payment PROCESSING and key IN_PROGRESS [paymentId={}, recordId={}, errorCode={}, status={}]",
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
        problem.put("instance", MERCHANT_PAYMENT_INSTANCE_PATH);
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
        if (amount.scale() > MAX_SCALE) {
            throw new BusinessRuleException(
                    "INVALID_AMOUNT_SCALE",
                    "Invalid Amount Scale",
                    "Payment amount must have at most " + MAX_SCALE + " decimal places."
            );
        }
        if (amount.signum() <= 0) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Payment amount must be greater than zero.");
        }
        return amount.setScale(MAX_SCALE, RoundingMode.UNNECESSARY);
    }

    private static String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.length() > MerchantPaymentCommandRequest.MAX_DESCRIPTION_LENGTH) {
            throw new BusinessRuleException(
                    "INVALID_DESCRIPTION",
                    "Description must not exceed " + MerchantPaymentCommandRequest.MAX_DESCRIPTION_LENGTH + " characters."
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

package com.payflow.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.util.HashUtils;
import com.payflow.common.util.MoneyUtils;
import com.payflow.common.web.CorrelationIdFilter;
import com.payflow.outbox.service.OutboxService;
import com.payflow.payment.api.dto.RefundRequest;
import com.payflow.payment.api.dto.RefundResponse;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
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
 * Orchestrates idempotent full and partial refunds via immutable compensating journals linked
 * through {@code original_journal_id}. Reserves the refund amount under a pessimistic lock on the
 * original payment before calling {@code wallet-ledger-service} so concurrent partial refunds
 * can never over-refund.
 */
@Service
public class RefundService {

    private static final String ERROR_TYPE_PREFIX = "https://api.payflow.dev/errors/";
    private static final String UNKNOWN_CORRELATION_ID = "unknown";
    private static final int MAX_SCALE = 2;
    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final PaymentRepository paymentRepository;
    private final IdempotencyService idempotencyService;
    private final WalletLedgerClient walletLedgerClient;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public RefundService(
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
     * Issues an idempotent full or partial refund for {@code originalPaymentId}.
     */
    public PaymentHttpResult refund(
            UUID originalPaymentId,
            UUID callerUserId,
            Set<RoleName> callerRoles,
            String rawIdempotencyKey,
            RefundRequest request
    ) {
        Objects.requireNonNull(originalPaymentId, "originalPaymentId must not be null");
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String endpoint = "POST /api/v1/payments/" + originalPaymentId + "/refunds";
        String instancePath = "/api/v1/payments/" + originalPaymentId + "/refunds";
        String validatedKey = idempotencyService.validateKey(rawIdempotencyKey);
        BigDecimal scaleAmount = validateAndNormalizeAmount(request.amount());
        BigDecimal ledgerAmount = MoneyUtils.normalize(scaleAmount);
        String reason = normalizeReason(request.reason());

        RefundRequest canonical = new RefundRequest(scaleAmount, reason);
        String requestHash = HashUtils.canonicalJsonSha256(canonical, objectMapper);

        IdempotencyAcquireResult acquireResult =
                idempotencyService.acquire(callerUserId, validatedKey, endpoint, requestHash);
        if (acquireResult instanceof IdempotencyAcquireResult.Replay replay) {
            return new PaymentHttpResult(replay.responseStatus(), replay.responseBody());
        }

        UUID recordId = ((IdempotencyAcquireResult.Acquired) acquireResult).recordId();
        UUID refundPaymentId = null;
        boolean postingAttempted = false;
        try {
            // Read original payment & authorize strictly BEFORE acquiring any DB row lock.
            Payment snapshot = paymentRepository.findById(originalPaymentId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "PAYMENT_NOT_FOUND",
                            "Payment " + originalPaymentId + " was not found."
                    ));
            authorizeRefund(snapshot, callerUserId, callerRoles);

            // Step 1: Lock original payment, validate remainder, and persist PROCESSING reservation.
            Reservation reservation = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment original = paymentRepository.findByIdForUpdate(originalPaymentId)
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "PAYMENT_NOT_FOUND",
                                "Payment " + originalPaymentId + " was not found."
                        ));
                validateRefundable(original);

                BigDecimal alreadyReserved = MoneyUtils.normalize(
                        paymentRepository.sumReservedOrSucceededRefundAmount(original.getId()));
                BigDecimal remainder = MoneyUtils.normalize(original.getAmount().subtract(alreadyReserved));
                if (ledgerAmount.compareTo(remainder) > 0) {
                    throw new BusinessRuleException(
                            "REFUND_AMOUNT_EXCEEDS_REMAINDER",
                            "Refund Amount Exceeds Remainder",
                            "Requested refund exceeds remaining refundable amount (" + remainder.toPlainString() + ")."
                    );
                }

                String externalRef = "PAY-REF-" + UUID.randomUUID().toString()
                        .replace("-", "").substring(0, 20).toUpperCase();
                Payment refund = new Payment(
                        externalRef,
                        PaymentType.REFUND,
                        original.getDestinationAccountId(),
                        original.getSourceAccountId(),
                        original.getMerchantId(),
                        original.getId(),
                        ledgerAmount,
                        BigDecimal.ZERO,
                        original.getCurrency(),
                        callerUserId,
                        null
                );
                refund.markPending();
                refund.markProcessing();
                Payment savedRefund = paymentRepository.saveAndFlush(refund);
                return new Reservation(savedRefund.getId(), externalRef, original.getJournalId(),
                        original.getDestinationAccountId(), original.getSourceAccountId(), original.getCurrency());
            }));
            refundPaymentId = reservation.refundPaymentId();

            // Step 2: Post compensating immutable journal linked via originalJournalId outside DB lock.
            JournalPostingPayload payload = new JournalPostingPayload(
                    reservation.externalRef(),
                    "REFUND",
                    reservation.currency(),
                    "Refund for payment " + originalPaymentId,
                    reservation.originalJournalId(),
                    callerUserId,
                    List.of(
                            new JournalPostingPayload.Leg(reservation.debitAccountId(), "DEBIT", ledgerAmount),
                            new JournalPostingPayload.Leg(reservation.creditAccountId(), "CREDIT", ledgerAmount)
                    )
            );
            postingAttempted = true;
            JournalPostingResponse journal = walletLedgerClient.postJournal(payload);

            // Step 3: Mark refund SUCCEEDED and transition original payment status atomically.
            final UUID finalRefundId = refundPaymentId;
            String responseJson = Objects.requireNonNull(transactionTemplate.execute(status -> {
                Payment refund = paymentRepository.findById(finalRefundId).orElseThrow();
                refund.markSucceeded(journal.journalId());
                Payment savedRefund = paymentRepository.saveAndFlush(refund);

                Payment original = paymentRepository.findByIdForUpdate(originalPaymentId).orElseThrow();
                BigDecimal totalSucceeded = MoneyUtils.normalize(
                        paymentRepository.sumSucceededRefundAmount(original.getId()));
                BigDecimal remaining = MoneyUtils.normalize(original.getAmount().subtract(totalSucceeded));
                if (remaining.signum() == 0) {
                    original.markRefunded();
                } else {
                    original.markPartiallyRefunded();
                }
                Payment updatedOriginal = paymentRepository.saveAndFlush(original);

                RefundResponse response = new RefundResponse(
                        savedRefund.getId(),
                        savedRefund.getExternalRef(),
                        savedRefund.getPaymentType(),
                        updatedOriginal.getId(),
                        updatedOriginal.getStatus(),
                        savedRefund.getSourceAccountId(),
                        savedRefund.getDestinationAccountId(),
                        savedRefund.getJournalId(),
                        updatedOriginal.getJournalId(),
                        savedRefund.getAmount(),
                        totalSucceeded,
                        remaining,
                        savedRefund.getCurrency(),
                        savedRefund.getStatus(),
                        savedRefund.getCreatedAt()
                );
                String json = serializeJson(response);
                Map<String, Object> eventPayload = new LinkedHashMap<>();
                eventPayload.put("refundPaymentId", savedRefund.getId());
                eventPayload.put("originalPaymentId", updatedOriginal.getId());
                eventPayload.put("originalPaymentStatus", updatedOriginal.getStatus().name());
                if (updatedOriginal.getMerchantId() != null) {
                    eventPayload.put("merchantId", updatedOriginal.getMerchantId());
                }
                eventPayload.put("amount", savedRefund.getAmount());
                eventPayload.put("currency", savedRefund.getCurrency());
                eventPayload.put("journalId", savedRefund.getJournalId());
                outboxService.enqueue("PAYMENT", savedRefund.getId(), "REFUND_SUCCEEDED", eventPayload);
                idempotencyService.markCompleted(recordId, HttpStatus.CREATED.value(), json);
                return json;
            }));

            log.info("Refund completed [refundPaymentId={}, originalPaymentId={}, journalId={}, currency={}]",
                    refundPaymentId, originalPaymentId, journal.journalId(), reservation.currency());
            return new PaymentHttpResult(HttpStatus.CREATED.value(), responseJson);
        } catch (PayFlowException ex) {
            if (ex.getStatus().is5xxServerError()) {
                if (postingAttempted) {
                    log.error("Ambiguous downstream failure during refund posting; leaving refund PROCESSING and key IN_PROGRESS [refundPaymentId={}, recordId={}, errorCode={}, status={}]",
                            refundPaymentId, recordId, ex.getErrorCode(), ex.getStatus().value());
                } else {
                    markRefundFailedIfPresent(refundPaymentId, ex);
                    idempotencyService.markFailed(recordId, null, null);
                }
                throw ex;
            }
            markRefundFailedIfPresent(refundPaymentId, ex);
            recordFailure(recordId, instancePath, ex);
            throw ex;
        }
    }

    private void authorizeRefund(Payment original, UUID callerUserId, Set<RoleName> callerRoles) {
        if (callerRoles.contains(RoleName.ROLE_ADMIN)) {
            return;
        }
        if (original.getMerchantId() == null) {
            throw new ForbiddenOperationException(
                    "REFUND_ACCESS_DENIED",
                    "Only the payment's merchant or an Admin may refund this payment."
            );
        }
        AccountSnapshot merchantWallet = walletLedgerClient.getAccount(original.getDestinationAccountId());
        if (!callerUserId.equals(merchantWallet.ownerUserId())) {
            throw new ForbiddenOperationException(
                    "REFUND_ACCESS_DENIED",
                    "You do not have permission to refund this merchant's payment."
            );
        }
    }

    private static void validateRefundable(Payment original) {
        if (original.getPaymentType() == PaymentType.REFUND || original.getPaymentType() == PaymentType.REVERSAL) {
            throw new BusinessRuleException(
                    "PAYMENT_NOT_REFUNDABLE",
                    "Payment Not Refundable",
                    "Refund and reversal payments cannot be refunded."
            );
        }
        if (original.getStatus() != PaymentStatus.SUCCEEDED
                && original.getStatus() != PaymentStatus.PARTIALLY_REFUNDED) {
            throw new BusinessRuleException(
                    "PAYMENT_NOT_REFUNDABLE",
                    "Payment Not Refundable",
                    "Payment in status " + original.getStatus() + " cannot be refunded."
            );
        }
        if (original.getJournalId() == null) {
            throw new BusinessRuleException(
                    "PAYMENT_NOT_REFUNDABLE",
                    "Payment Not Refundable",
                    "Payment has no settled ledger journal to reverse."
            );
        }
    }

    private void markRefundFailedIfPresent(UUID refundPaymentId, PayFlowException ex) {
        if (refundPaymentId == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status ->
                paymentRepository.findById(refundPaymentId).ifPresent(refund -> {
                    if (!refund.getStatus().isTerminal()) {
                        String failureReason = ex.getErrorCode() + ": " + ex.getMessage();
                        if (failureReason.length() > Payment.MAX_FAILURE_REASON_LENGTH) {
                            failureReason = failureReason.substring(0, Payment.MAX_FAILURE_REASON_LENGTH);
                        }
                        refund.markFailed(failureReason);
                        paymentRepository.saveAndFlush(refund);
                    }
                }));
    }

    private void recordFailure(UUID recordId, String instancePath, PayFlowException ex) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UNKNOWN_CORRELATION_ID;
        }
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", ERROR_TYPE_PREFIX + ex.getErrorCode().toLowerCase(Locale.ROOT).replace('_', '-'));
        problem.put("title", ex.getTitle());
        problem.put("status", ex.getStatus().value());
        problem.put("detail", ex.getMessage());
        problem.put("instance", instancePath);
        problem.put("errorCode", ex.getErrorCode());
        problem.put("correlationId", correlationId);
        problem.put("timestamp", Instant.now().toString());
        idempotencyService.markFailed(recordId, ex.getStatus().value(), serializeJson(problem));
    }

    private static BigDecimal validateAndNormalizeAmount(BigDecimal amount) {
        if (amount == null) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Refund amount is required.");
        }
        if (amount.scale() > MAX_SCALE) {
            throw new BusinessRuleException(
                    "INVALID_AMOUNT_SCALE",
                    "Invalid Amount Scale",
                    "Refund amount must have at most " + MAX_SCALE + " decimal places."
            );
        }
        if (amount.signum() <= 0) {
            throw new BusinessRuleException("INVALID_AMOUNT", "Refund amount must be greater than zero.");
        }
        return amount.setScale(MAX_SCALE, RoundingMode.UNNECESSARY);
    }

    private static String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.length() > RefundRequest.MAX_REASON_LENGTH) {
            throw new BusinessRuleException(
                    "INVALID_REASON",
                    "Reason must not exceed " + RefundRequest.MAX_REASON_LENGTH + " characters."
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

    private record Reservation(
            UUID refundPaymentId,
            String externalRef,
            UUID originalJournalId,
            UUID debitAccountId,
            UUID creditAccountId,
            String currency
    ) {
    }
}

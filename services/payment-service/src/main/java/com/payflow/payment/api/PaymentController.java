package com.payflow.payment.api;

import com.payflow.common.web.PagedResponse;
import com.payflow.payment.api.dto.DepositRequest;
import com.payflow.payment.api.dto.PaymentSummaryResponse;
import com.payflow.payment.api.dto.RefundRequest;
import com.payflow.payment.api.dto.TransferRequest;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.security.SecurityUtils;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.payment.service.PaymentHttpResult;
import com.payflow.payment.service.PaymentQueryService;
import com.payflow.payment.service.PaymentService;
import com.payflow.payment.service.RefundService;
import com.payflow.payment.service.TransferService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated payment, transfer, and history endpoints enforcing {@code Idempotency-Key} on
 * money-moving operations and participant/Admin/Auditor access control on reads.
 */
@RestController
public class PaymentController {

    private final PaymentService paymentService;
    private final TransferService transferService;
    private final PaymentQueryService paymentQueryService;
    private final RefundService refundService;

    public PaymentController(
            PaymentService paymentService,
            TransferService transferService,
            PaymentQueryService paymentQueryService,
            RefundService refundService
    ) {
        this.paymentService = Objects.requireNonNull(paymentService, "paymentService must not be null");
        this.transferService = Objects.requireNonNull(transferService, "transferService must not be null");
        this.paymentQueryService = Objects.requireNonNull(paymentQueryService, "paymentQueryService must not be null");
        this.refundService = Objects.requireNonNull(refundService, "refundService must not be null");
    }

    /**
     * Initiates an idempotent simulated wallet top-up from {@code SYSTEM_CLEARING}.
     */
    @PostMapping("/api/v1/payments/deposits")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> deposit(
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody DepositRequest request
    ) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        PaymentHttpResult result = paymentService.deposit(currentUserId, currentRoles, idempotencyKey, request);
        return toJsonResponse(result);
    }

    /**
     * Initiates an idempotent wallet-to-wallet P2P transfer with configurable fee routing.
     */
    @PostMapping("/api/v1/transfers")
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT')")
    public ResponseEntity<String> transfer(
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody TransferRequest request
    ) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        PaymentHttpResult result = transferService.transfer(currentUserId, currentRoles, idempotencyKey, request);
        return toJsonResponse(result);
    }

    /**
     * Returns paginated payment history filtered by optional account, status, type, and date range.
     */
    @GetMapping("/api/v1/payments")
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT', 'ADMIN', 'AUDITOR')")
    public ResponseEntity<PagedResponse<PaymentSummaryResponse>> listPayments(
            @RequestParam(required = false) UUID accountId,
            @RequestParam(required = false) PaymentStatus status,
            @RequestParam(required = false) PaymentType paymentType,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        return ResponseEntity.ok(paymentQueryService.listPayments(
                currentUserId, currentRoles, accountId, status, paymentType, from, to, page, size));
    }

    /**
     * Returns a single payment visible to its participants, {@code ROLE_ADMIN}, or {@code ROLE_AUDITOR}.
     */
    @GetMapping("/api/v1/payments/{paymentId}")
    @PreAuthorize("hasAnyRole('USER', 'MERCHANT', 'ADMIN', 'AUDITOR')")
    public ResponseEntity<PaymentSummaryResponse> getPayment(@PathVariable UUID paymentId) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        return ResponseEntity.ok(paymentQueryService.getPayment(paymentId, currentUserId, currentRoles));
    }

    /**
     * Issues an idempotent full or partial refund for a settled payment.
     */
    @PostMapping("/api/v1/payments/{paymentId}/refunds")
    @PreAuthorize("hasAnyRole('MERCHANT', 'ADMIN')")
    public ResponseEntity<String> refundPayment(
            @PathVariable UUID paymentId,
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody RefundRequest request
    ) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        PaymentHttpResult result = refundService.refund(
                paymentId, currentUserId, currentRoles, idempotencyKey, request);
        return toJsonResponse(result);
    }

    private static ResponseEntity<String> toJsonResponse(PaymentHttpResult result) {
        MediaType contentType = result.status() >= 400
                ? MediaType.APPLICATION_PROBLEM_JSON
                : MediaType.APPLICATION_JSON;
        return ResponseEntity.status(result.status())
                .contentType(contentType)
                .body(result.body());
    }
}

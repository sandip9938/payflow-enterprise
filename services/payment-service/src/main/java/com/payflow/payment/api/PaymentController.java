package com.payflow.payment.api;

import com.payflow.payment.api.dto.DepositRequest;
import com.payflow.payment.security.RoleName;
import com.payflow.payment.security.SecurityUtils;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.payment.service.PaymentHttpResult;
import com.payflow.payment.service.PaymentService;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated payment endpoints enforcing {@code Idempotency-Key} on money-moving operations.
 */
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = Objects.requireNonNull(paymentService, "paymentService must not be null");
    }

    /**
     * Initiates an idempotent simulated wallet top-up from {@code SYSTEM_CLEARING}.
     */
    @PostMapping("/deposits")
    @PreAuthorize("hasAnyRole('USER', 'ADMIN')")
    public ResponseEntity<String> deposit(
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody DepositRequest request
    ) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        PaymentHttpResult result = paymentService.deposit(currentUserId, currentRoles, idempotencyKey, request);
        MediaType contentType = result.status() >= 400
                ? MediaType.APPLICATION_PROBLEM_JSON
                : MediaType.APPLICATION_JSON;
        return ResponseEntity.status(result.status())
                .contentType(contentType)
                .body(result.body());
    }
}

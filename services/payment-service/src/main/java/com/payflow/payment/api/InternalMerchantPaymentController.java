package com.payflow.payment.api;

import com.payflow.payment.api.dto.MerchantPaymentCommandRequest;
import com.payflow.payment.service.IdempotencyService;
import com.payflow.payment.service.MerchantPaymentService;
import com.payflow.payment.service.PaymentHttpResult;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal S2S endpoint invoked by {@code merchant-service} after validating {@code X-API-Key}.
 * Protected by {@code X-Internal-Service-Token} via
 * {@link com.payflow.payment.config.InternalPaymentWebMvcConfig}.
 */
@RestController
@RequestMapping("/internal/v1/merchant-payments")
public class InternalMerchantPaymentController {

    private final MerchantPaymentService merchantPaymentService;

    public InternalMerchantPaymentController(MerchantPaymentService merchantPaymentService) {
        this.merchantPaymentService = Objects.requireNonNull(
                merchantPaymentService, "merchantPaymentService must not be null");
    }

    @PostMapping
    public ResponseEntity<String> collect(
            @RequestHeader(value = IdempotencyService.IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody MerchantPaymentCommandRequest request
    ) {
        PaymentHttpResult result = merchantPaymentService.collect(idempotencyKey, request);
        MediaType contentType = result.status() >= 400
                ? MediaType.APPLICATION_PROBLEM_JSON
                : MediaType.APPLICATION_JSON;
        return ResponseEntity.status(result.status())
                .contentType(contentType)
                .body(result.body());
    }
}

package com.payflow.merchant.api;

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.PayFlowException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.merchant.api.dto.MerchantCheckoutRequest;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.domain.MerchantStatus;
import com.payflow.merchant.integration.HttpPaymentOrchestrationClient;
import com.payflow.merchant.integration.PaymentOrchestrationClient;
import com.payflow.merchant.integration.PaymentOrchestrationClient.MerchantPaymentPayload;
import com.payflow.merchant.integration.PaymentOrchestrationClient.PaymentClientResult;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.security.MerchantApiKeyPrincipal;
import com.payflow.merchant.security.SecurityUtils;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated S2S merchant checkout endpoint collecting customer wallet payments net of
 * configured basis-point ({@code fee_bps}) platform fees.
 */
@RestController
@RequestMapping("/api/v1/merchant-payments")
public class MerchantPaymentController {

    private final MerchantRepository merchantRepository;
    private final PaymentOrchestrationClient paymentClient;

    public MerchantPaymentController(
            MerchantRepository merchantRepository,
            PaymentOrchestrationClient paymentClient
    ) {
        this.merchantRepository = Objects.requireNonNull(merchantRepository, "merchantRepository must not be null");
        this.paymentClient = Objects.requireNonNull(paymentClient, "paymentClient must not be null");
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ROLE_MERCHANT_API_KEY')")
    public ResponseEntity<String> collectPayment(
            @RequestHeader(value = HttpPaymentOrchestrationClient.IDEMPOTENCY_KEY_HEADER, required = false)
            String idempotencyKey,
            @Valid @RequestBody MerchantCheckoutRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new PayFlowException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IDEMPOTENCY_KEY",
                    "Missing Idempotency-Key",
                    "Header 'Idempotency-Key' is required."
            ) {
            };
        }

        MerchantApiKeyPrincipal principal = SecurityUtils.getApiKeyPrincipal();
        Merchant merchant = merchantRepository.findById(principal.merchantId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "MERCHANT_NOT_FOUND",
                        "Authenticated merchant was not found."
                ));
        if (merchant.getStatus() != MerchantStatus.ACTIVE) {
            throw new BusinessRuleException(
                    "MERCHANT_NOT_ACTIVE",
                    "Merchant Not Active",
                    "Merchant must be ACTIVE to collect payments."
            );
        }
        if (merchant.getWalletAccountId() == null) {
            throw new BusinessRuleException(
                    "MERCHANT_WALLET_NOT_PROVISIONED",
                    "Merchant Wallet Unavailable",
                    "Merchant wallet has not been provisioned yet."
            );
        }

        MerchantPaymentPayload payload = new MerchantPaymentPayload(
                merchant.getId(),
                merchant.getOwnerUserId(),
                merchant.getWalletAccountId(),
                merchant.getFeeBps(),
                request.customerAccountId(),
                request.amount(),
                request.currency(),
                request.description()
        );
        PaymentClientResult result = paymentClient.collectMerchantPayment(idempotencyKey, payload);
        MediaType contentType = result.status() >= 400
                ? MediaType.APPLICATION_PROBLEM_JSON
                : MediaType.APPLICATION_JSON;
        return ResponseEntity.status(result.status())
                .contentType(contentType)
                .body(result.body());
    }
}

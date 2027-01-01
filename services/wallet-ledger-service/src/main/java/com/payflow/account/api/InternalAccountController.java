package com.payflow.account.api;

import com.payflow.account.service.AccountProvisioningResult;
import com.payflow.account.service.AccountService;
import com.payflow.account.service.InternalServiceTokenVerifier;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal service-to-service endpoint for idempotent wallet provisioning.
 * Intentionally excluded from API Gateway routes and protected by a constant-time shared token check.
 */
@RestController
@RequestMapping("/internal/v1/accounts")
public class InternalAccountController {

    private final AccountService accountService;
    private final InternalServiceTokenVerifier tokenVerifier;

    public InternalAccountController(
            AccountService accountService,
            InternalServiceTokenVerifier tokenVerifier
    ) {
        this.accountService = Objects.requireNonNull(accountService, "accountService must not be null");
        this.tokenVerifier = Objects.requireNonNull(tokenVerifier, "tokenVerifier must not be null");
    }

    /**
     * Provisions a personal wallet idempotently: returns {@code 201 Created} when newly created
     * and {@code 200 OK} when returning the existing wallet.
     */
    @PostMapping("/personal")
    public ResponseEntity<AccountSummaryResponse> provisionPersonalWallet(
            @RequestHeader(value = InternalServiceTokenVerifier.INTERNAL_TOKEN_HEADER, required = false)
            String serviceToken,
            @Valid @RequestBody ProvisionPersonalWalletRequest request
    ) {
        tokenVerifier.verify(serviceToken);
        AccountProvisioningResult result =
                accountService.provisionPersonalWallet(request.ownerUserId(), request.currency());
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(AccountSummaryResponse.from(result.account()));
    }
}

package com.payflow.account.api;

import com.payflow.account.service.AccountProvisioningResult;
import com.payflow.account.service.AccountService;
import jakarta.validation.Valid;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal service-to-service endpoint for idempotent wallet provisioning.
 * Intentionally excluded from API Gateway routes; authentication via
 * {@code X-Internal-Service-Token} is enforced before payload parsing and validation by
 * {@link InternalServiceAuthInterceptor}.
 */
@RestController
@RequestMapping("/internal/v1/accounts")
public class InternalAccountController {

    private final AccountService accountService;

    public InternalAccountController(AccountService accountService) {
        this.accountService = Objects.requireNonNull(accountService, "accountService must not be null");
    }

    /**
     * Provisions a personal wallet idempotently: returns {@code 201 Created} when newly created
     * and {@code 200 OK} when returning the existing wallet.
     */
    @PostMapping("/personal")
    public ResponseEntity<AccountSummaryResponse> provisionPersonalWallet(
            @Valid @RequestBody ProvisionPersonalWalletRequest request
    ) {
        AccountProvisioningResult result =
                accountService.provisionPersonalWallet(request.ownerUserId(), request.currency());
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(AccountSummaryResponse.from(result.account()));
    }
}

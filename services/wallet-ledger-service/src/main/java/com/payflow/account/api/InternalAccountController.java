package com.payflow.account.api;

import com.payflow.account.domain.AccountType;
import com.payflow.account.service.AccountProvisioningResult;
import com.payflow.account.service.AccountService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal service-to-service endpoints for idempotent wallet provisioning and account lookup.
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

    /**
     * Provisions a merchant wallet idempotently: returns {@code 201 Created} when newly created
     * and {@code 200 OK} when returning the existing wallet.
     */
    @PostMapping("/merchant")
    public ResponseEntity<AccountSummaryResponse> provisionMerchantWallet(
            @Valid @RequestBody ProvisionMerchantWalletRequest request
    ) {
        AccountProvisioningResult result = accountService.provisionMerchantWallet(
                request.merchantId(), request.ownerUserId(), request.currency());
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(AccountSummaryResponse.from(result.account()));
    }

    /**
     * Retrieves an account by ID for internal orchestration services (e.g., {@code payment-service}).
     */
    @GetMapping("/{accountId}")
    public ResponseEntity<AccountSummaryResponse> getAccountById(@PathVariable UUID accountId) {
        return ResponseEntity.ok(AccountSummaryResponse.from(accountService.getAccountById(accountId)));
    }

    /**
     * Lists all accounts owned by the given user for internal authorization and history queries.
     */
    @GetMapping
    public ResponseEntity<List<AccountSummaryResponse>> listAccountsByOwner(@RequestParam UUID ownerUserId) {
        return ResponseEntity.ok(accountService.listAccountsForUser(ownerUserId).stream()
                .map(AccountSummaryResponse::from)
                .toList());
    }

    /**
     * Resolves a seeded platform system account for the requested currency.
     */
    @GetMapping("/system")
    public ResponseEntity<AccountSummaryResponse> getSystemAccount(
            @RequestParam AccountType accountType,
            @RequestParam String currency
    ) {
        return ResponseEntity.ok(AccountSummaryResponse.from(
                accountService.getSystemAccount(accountType, currency)));
    }
}

package com.payflow.account.api;

import com.payflow.account.security.SecurityUtils;
import com.payflow.account.service.AccountService;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only REST endpoints for operational wallet controls (freeze, unfreeze, close).
 */
@RestController
@RequestMapping("/api/v1/admin/accounts")
public class AdminAccountController {

    private final AccountService accountService;

    public AdminAccountController(AccountService accountService) {
        this.accountService = Objects.requireNonNull(accountService, "accountService must not be null");
    }

    /**
     * Updates an account's operational status ({@code ACTIVE}, {@code FROZEN}, or {@code CLOSED}).
     */
    @PatchMapping("/{accountId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AccountSummaryResponse> updateAccountStatus(
            @PathVariable UUID accountId,
            @Valid @RequestBody UpdateAccountStatusRequest request
    ) {
        UUID adminUserId = SecurityUtils.getCurrentUserId();
        return ResponseEntity.ok(AccountSummaryResponse.from(
                accountService.updateAccountStatus(accountId, adminUserId, request.status(), request.reason())
        ));
    }
}

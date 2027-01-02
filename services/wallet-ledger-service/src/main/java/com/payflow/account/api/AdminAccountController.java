package com.payflow.account.api;

import com.payflow.account.domain.AccountStatus;
import com.payflow.account.domain.AccountType;
import com.payflow.account.security.SecurityUtils;
import com.payflow.account.service.AccountService;
import com.payflow.common.web.PagedResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin and Auditor REST endpoints for searching wallets and operational controls (freeze, unfreeze, close).
 */
@RestController
@Validated
@RequestMapping("/api/v1/admin/accounts")
public class AdminAccountController {

    private final AccountService accountService;

    public AdminAccountController(AccountService accountService) {
        this.accountService = Objects.requireNonNull(accountService, "accountService must not be null");
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")
    public ResponseEntity<PagedResponse<AccountSummaryResponse>> listAccounts(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) AccountStatus status,
            @RequestParam(required = false) AccountType accountType,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        PagedResponse<com.payflow.account.domain.Account> accounts = accountService.listAccountsForAdmin(
                query, status, accountType, page, size);
        return ResponseEntity.ok(new PagedResponse<>(
                accounts.content().stream().map(AccountSummaryResponse::from).toList(),
                accounts.page(),
                accounts.size(),
                accounts.totalElements(),
                accounts.totalPages(),
                accounts.first(),
                accounts.last(),
                accounts.hasNext(),
                accounts.hasPrevious()
        ));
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

package com.payflow.account.api;

import com.payflow.account.security.RoleName;
import com.payflow.account.security.SecurityUtils;
import com.payflow.account.service.AccountService;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated wallet account read endpoints enforcing strict ownership isolation
 * (with read-all access for {@code ROLE_ADMIN} and {@code ROLE_AUDITOR}).
 */
@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = Objects.requireNonNull(accountService, "accountService must not be null");
    }

    /**
     * Returns all wallet accounts owned by the authenticated caller.
     */
    @GetMapping
    public ResponseEntity<List<AccountSummaryResponse>> listMyAccounts() {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        List<AccountSummaryResponse> accounts = accountService.listAccountsForUser(currentUserId).stream()
                .map(AccountSummaryResponse::from)
                .toList();
        return ResponseEntity.ok(accounts);
    }

    /**
     * Returns a single account if the caller owns it or holds {@code ROLE_ADMIN} / {@code ROLE_AUDITOR}.
     */
    @GetMapping("/{accountId}")
    public ResponseEntity<AccountSummaryResponse> getAccount(@PathVariable UUID accountId) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        return ResponseEntity.ok(AccountSummaryResponse.from(
                accountService.getAccountForCaller(accountId, currentUserId, currentRoles)
        ));
    }
}

package com.payflow.ledger.api;

import com.payflow.account.security.RoleName;
import com.payflow.account.security.SecurityUtils;
import com.payflow.common.web.PagedResponse;
import com.payflow.ledger.domain.LedgerDirection;
import com.payflow.ledger.service.LedgerQueryService;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated read-only endpoint exposing chronological, filterable, paginated immutable
 * ledger statements for wallet owners, {@code ROLE_ADMIN}, and {@code ROLE_AUDITOR}.
 */
@RestController
@RequestMapping("/api/v1/accounts")
public class LedgerController {

    private final LedgerQueryService ledgerQueryService;

    public LedgerController(LedgerQueryService ledgerQueryService) {
        this.ledgerQueryService = Objects.requireNonNull(ledgerQueryService, "ledgerQueryService must not be null");
    }

    /**
     * Returns a paginated ledger statement ordered newest first ({@code created_at DESC, id DESC}).
     * Sizes above {@link LedgerQueryService#MAX_PAGE_SIZE} (100) are capped at 100.
     */
    @GetMapping("/{accountId}/ledger")
    public ResponseEntity<PagedResponse<LedgerStatementEntryResponse>> getAccountLedger(
            @PathVariable UUID accountId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) LedgerDirection direction,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or greater") int page,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "size must be at least 1") int size
    ) {
        UUID currentUserId = SecurityUtils.getCurrentUserId();
        Set<RoleName> currentRoles = SecurityUtils.getCurrentUserRoles();
        return ResponseEntity.ok(ledgerQueryService.getAccountStatement(
                accountId, currentUserId, currentRoles, from, to, direction, page, size
        ));
    }
}

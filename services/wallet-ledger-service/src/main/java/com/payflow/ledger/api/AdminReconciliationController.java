package com.payflow.ledger.api;

import com.payflow.ledger.service.ReconciliationReport;
import com.payflow.ledger.service.ReconciliationService;
import java.util.Objects;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only Admin and Auditor endpoint executing an on-demand double-entry ledger reconciliation.
 */
@RestController
@RequestMapping("/api/v1/admin/reconciliation")
public class AdminReconciliationController {

    private final ReconciliationService reconciliationService;

    public AdminReconciliationController(ReconciliationService reconciliationService) {
        this.reconciliationService = Objects.requireNonNull(
                reconciliationService, "reconciliationService must not be null");
    }

    @GetMapping("/run")
    @PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")
    public ResponseEntity<ReconciliationReport> run() {
        return ResponseEntity.ok(reconciliationService.reconcile());
    }
}

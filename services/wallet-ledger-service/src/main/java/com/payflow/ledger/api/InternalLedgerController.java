package com.payflow.ledger.api;

import com.payflow.ledger.service.LedgerPostingCommand;
import com.payflow.ledger.service.LedgerPostingLeg;
import com.payflow.ledger.service.LedgerPostingResult;
import com.payflow.ledger.service.LedgerService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal service-to-service endpoint for atomic double-entry journal postings.
 * Protected by {@code X-Internal-Service-Token} via {@code InternalWebMvcConfig}
 * and excluded from API Gateway routes.
 */
@RestController
@RequestMapping("/internal/v1/ledger")
public class InternalLedgerController {

    private final LedgerService ledgerService;

    public InternalLedgerController(LedgerService ledgerService) {
        this.ledgerService = Objects.requireNonNull(ledgerService, "ledgerService must not be null");
    }

    @PostMapping("/postings")
    public ResponseEntity<InternalLedgerPostingResponse> postJournal(
            @Valid @RequestBody InternalLedgerPostingRequest request
    ) {
        List<LedgerPostingLeg> legs = request.legs().stream()
                .map(leg -> new LedgerPostingLeg(leg.accountId(), leg.direction(), leg.amount()))
                .toList();
        LedgerPostingResult result = ledgerService.post(new LedgerPostingCommand(
                request.referenceCode(),
                request.txType(),
                request.currency(),
                request.description(),
                request.originalJournalId(),
                request.createdBy(),
                legs
        ));
        return ResponseEntity.status(HttpStatus.CREATED).body(InternalLedgerPostingResponse.from(result));
    }
}

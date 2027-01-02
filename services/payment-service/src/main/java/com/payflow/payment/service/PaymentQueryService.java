package com.payflow.payment.service;

import com.payflow.common.exception.BusinessRuleException;
import com.payflow.common.exception.ForbiddenOperationException;
import com.payflow.common.exception.ResourceNotFoundException;
import com.payflow.common.web.PagedResponse;
import com.payflow.payment.api.dto.PaymentSummaryResponse;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentStatus;
import com.payflow.payment.domain.PaymentType;
import com.payflow.payment.integration.WalletLedgerClient;
import com.payflow.payment.integration.WalletLedgerClient.AccountSnapshot;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.security.RoleName;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only query service for searchable, paginated payment history and single-payment inspection.
 * Enforces participant-only access control for standard users/merchants while granting read-all
 * visibility to {@code ROLE_ADMIN} and {@code ROLE_AUDITOR}.
 */
@Service
public class PaymentQueryService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private static final Sort DEFAULT_SORT = Sort.by(
            Sort.Order.desc("createdAt"),
            Sort.Order.desc("id")
    );

    private final PaymentRepository paymentRepository;
    private final WalletLedgerClient walletLedgerClient;

    public PaymentQueryService(
            PaymentRepository paymentRepository,
            WalletLedgerClient walletLedgerClient
    ) {
        this.paymentRepository = Objects.requireNonNull(paymentRepository, "paymentRepository must not be null");
        this.walletLedgerClient = Objects.requireNonNull(walletLedgerClient, "walletLedgerClient must not be null");
    }

    /**
     * Lists payments matching optional filters ordered {@code created_at DESC, id DESC}.
     */
    @Transactional(readOnly = true)
    public PagedResponse<PaymentSummaryResponse> listPayments(
            UUID callerUserId,
            Set<RoleName> callerRoles,
            UUID accountId,
            PaymentStatus status,
            PaymentType paymentType,
            Instant from,
            Instant to,
            int page,
            int size
    ) {
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");

        if (page < 0) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page index must be zero or greater.");
        }
        if (size < 1) {
            throw new BusinessRuleException("INVALID_PAGINATION", "Page size must be at least 1.");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessRuleException(
                    "INVALID_DATE_RANGE",
                    "Invalid Date Range",
                    "Query parameter 'from' must not be after 'to'."
            );
        }

        int effectiveSize = Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(page, effectiveSize, DEFAULT_SORT);
        boolean privileged = hasReadAllRole(callerRoles);

        Set<UUID> allowedAccountIds = null;
        if (!privileged) {
            allowedAccountIds = walletLedgerClient.getAccountsByOwner(callerUserId).stream()
                    .map(AccountSnapshot::id)
                    .collect(Collectors.toSet());
            if (accountId != null && !allowedAccountIds.contains(accountId)) {
                throw new ForbiddenOperationException(
                        "ACCOUNT_ACCESS_DENIED",
                        "You do not have permission to view payments for this account."
                );
            }
            if (allowedAccountIds.isEmpty()) {
                return new PagedResponse<>(List.of(), page, effectiveSize, 0, 0, true, true, false, page > 0);
            }
        }

        final Set<UUID> participantScope = allowedAccountIds;
        Specification<Payment> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (accountId != null) {
                predicates.add(cb.or(
                        cb.equal(root.get("sourceAccountId"), accountId),
                        cb.equal(root.get("destinationAccountId"), accountId)
                ));
            } else if (participantScope != null) {
                predicates.add(cb.or(
                        root.get("sourceAccountId").in(participantScope),
                        root.get("destinationAccountId").in(participantScope)
                ));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (paymentType != null) {
                predicates.add(cb.equal(root.get("paymentType"), paymentType));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<PaymentSummaryResponse> result = paymentRepository.findAll(spec, pageable)
                .map(PaymentSummaryResponse::from);
        return PagedResponse.from(result);
    }

    /**
     * Fetches a single payment record enforcing participant, {@code ROLE_ADMIN}, or
     * {@code ROLE_AUDITOR} authorization.
     */
    @Transactional(readOnly = true)
    public PaymentSummaryResponse getPayment(
            UUID paymentId,
            UUID callerUserId,
            Set<RoleName> callerRoles
    ) {
        Objects.requireNonNull(paymentId, "paymentId must not be null");
        Objects.requireNonNull(callerUserId, "callerUserId must not be null");
        Objects.requireNonNull(callerRoles, "callerRoles must not be null");

        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "PAYMENT_NOT_FOUND",
                        "Payment " + paymentId + " was not found."
                ));

        if (!hasReadAllRole(callerRoles)) {
            Set<UUID> ownedAccountIds = walletLedgerClient.getAccountsByOwner(callerUserId).stream()
                    .map(AccountSnapshot::id)
                    .collect(Collectors.toSet());
            boolean isParticipant = ownedAccountIds.contains(payment.getSourceAccountId())
                    || ownedAccountIds.contains(payment.getDestinationAccountId());
            if (!isParticipant) {
                throw new ForbiddenOperationException(
                        "PAYMENT_ACCESS_DENIED",
                        "You do not have permission to view this payment."
                );
            }
        }
        return PaymentSummaryResponse.from(payment);
    }

    private static boolean hasReadAllRole(Set<RoleName> roles) {
        return roles.contains(RoleName.ROLE_ADMIN) || roles.contains(RoleName.ROLE_AUDITOR);
    }
}
